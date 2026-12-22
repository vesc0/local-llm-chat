import Foundation
import FoundationModels

struct AppleIntelligenceService: ChatService {
    func stream(_ messages: [Message]) -> AsyncThrowingStream<String, any Error> {
        AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    for try await event in stream(messages, tools: [], thinkingEnabled: true) {
                        if case .text(let token) = event { continuation.yield(token) }
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    func stream(_ messages: [Message], tools: [any AgentTool], thinkingEnabled: Bool) -> AsyncThrowingStream<ChatEvent, any Error> {
        AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    let history = Transcript(entries: messages.dropLast().map(Transcript.Entry.init))
                    let foundationTools = Self.wrap(tools: tools) { event in
                        continuation.yield(event)
                    }
                    let session = LanguageModelSession(tools: foundationTools, transcript: history)
                    var sent = ""
                    // Snapshots are cumulative; yield only the new suffix.
                    for try await snapshot in session.streamResponse(to: messages.last?.content ?? "") {
                        continuation.yield(.text(String(snapshot.content.dropFirst(sent.count))))
                        sent = snapshot.content
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    private static func wrap(
        tools: [any AgentTool],
        onEvent: @escaping @Sendable (ChatEvent) -> Void
    ) -> [any Tool] {
        tools.compactMap { tool in
            switch tool {
            case let t as CurrentDateTimeTool:
                FoundationDateTimeTool(tool: t, onEvent: onEvent)
            case let t as CalculateTool:
                FoundationCalculateTool(tool: t, onEvent: onEvent)
            case let t as WebSearchTool:
                FoundationWebSearchTool(tool: t, onEvent: onEvent)
            case let t as FetchWebpageTool:
                FoundationFetchWebpageTool(tool: t, onEvent: onEvent)
            default:
                nil
            }
        }
    }
}

// MARK: - Native FoundationModels Tool Adapters

private func runAdaptedTool(
    _ tool: any AgentTool,
    arguments: [String: String],
    onEvent: @Sendable (ChatEvent) -> Void
) async -> String {
    let recordId = UUID().uuidString
    let argsText = arguments.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value)" }.joined(separator: "\n")
    onEvent(.toolStarted(ToolCallRecord(
        id: recordId,
        name: tool.name,
        summary: tool.summary(for: arguments),
        arguments: argsText
    )))
    do {
        let output = try await tool.execute(arguments: arguments)
        onEvent(.toolFinished(id: recordId, result: output, isError: false))
        return output
    } catch {
        let message = "Tool error: \(error.localizedDescription)"
        onEvent(.toolFinished(id: recordId, result: message, isError: true))
        return message
    }
}

private struct FoundationDateTimeTool: Tool {
    let tool: CurrentDateTimeTool
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "get_current_datetime"
    let description = "Get the user's current local date, time, day of the week, and timezone."

    @Generable
    struct Arguments {}

    func call(arguments: Arguments) async throws -> String {
        await runAdaptedTool(tool, arguments: [:], onEvent: onEvent)
    }
}

private struct FoundationCalculateTool: Tool {
    let tool: CalculateTool
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "calculate"
    let description = "Evaluate a mathematical expression safely."

    @Generable
    struct Arguments {
        @Guide(description: "Math expression such as '(1250 * 0.18) + sqrt(144)'")
        let expression: String
    }

    func call(arguments: Arguments) async throws -> String {
        await runAdaptedTool(tool, arguments: ["expression": arguments.expression], onEvent: onEvent)
    }
}

private struct FoundationWebSearchTool: Tool {
    let tool: WebSearchTool
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "web_search"
    let description = "Search the internet for up-to-date information, news, facts, or documentation."

    @Generable
    struct Arguments {
        @Guide(description: "The search query")
        let query: String
    }

    func call(arguments: Arguments) async throws -> String {
        await runAdaptedTool(tool, arguments: ["query": arguments.query], onEvent: onEvent)
    }
}

private struct FoundationFetchWebpageTool: Tool {
    let tool: FetchWebpageTool
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "fetch_webpage"
    let description = "Fetch and read the main text content of a webpage URL."

    @Generable
    struct Arguments {
        @Guide(description: "The http or https URL to fetch")
        let url: String
    }

    func call(arguments: Arguments) async throws -> String {
        await runAdaptedTool(tool, arguments: ["url": arguments.url], onEvent: onEvent)
    }
}

extension SystemLanguageModel.Availability {
    var reason: String? {
        switch self {
        case .available: nil
        case .unavailable(.deviceNotEligible): "This device doesn't support Apple Intelligence."
        case .unavailable(.appleIntelligenceNotEnabled): "Turn on Apple Intelligence in the Settings app."
        case .unavailable(.modelNotReady): "Apple Intelligence is still downloading. Try again later."
        case .unavailable: "Apple Intelligence is unavailable."
        }
    }
}

private extension Transcript.Entry {
    init(_ message: Message) {
        let segments: [Transcript.Segment] = [.text(.init(content: message.content))]
        switch message.role {
        case .system: self = .instructions(.init(segments: segments, toolDefinitions: []))
        case .user: self = .prompt(.init(segments: segments))
        case .assistant: self = .response(.init(assetIDs: [], segments: segments))
        }
    }
}
