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
                    let guardActor = ToolCallGuard()
                    let foundationTools = Self.wrap(tools: tools, guardActor: guardActor) { event in
                        continuation.yield(event)
                    }
                    let session = LanguageModelSession(tools: foundationTools, transcript: history)
                    var sent = ""
                    // Snapshots are cumulative; yield only the new suffix.
                    for try await snapshot in session.streamResponse(to: messages.last?.prompt ?? "") {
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
        guardActor: ToolCallGuard,
        onEvent: @escaping @Sendable (ChatEvent) -> Void
    ) -> [any Tool] {
        tools.compactMap { tool in
            switch tool {
            case let t as CalculateTool:
                FoundationCalculateTool(tool: t, guardActor: guardActor, onEvent: onEvent)
            case let t as WebSearchTool:
                FoundationWebSearchTool(tool: t, guardActor: guardActor, onEvent: onEvent)
            case let t as FetchWebpageTool:
                FoundationFetchWebpageTool(tool: t, guardActor: guardActor, onEvent: onEvent)
            default:
                nil
            }
        }
    }
}

// MARK: - Native FoundationModels Tool Adapters

private struct FoundationCalculateTool: Tool {
    let tool: CalculateTool
    let guardActor: ToolCallGuard
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "calculate"
    let description = "ONLY call when the user explicitly asks to compute a numeric math expression. Do NOT pass units, currency, or HH:MM times."

    @Generable
    struct Arguments {
        @Guide(description: "Pure numeric math expression containing only numbers, operators, and standard math functions.")
        let expression: String
    }

    func call(arguments: Arguments) async throws -> String {
        await guardActor.execute(tool: tool, name: name, arguments: ["expression": arguments.expression], onEvent: onEvent)
    }
}

private struct FoundationWebSearchTool: Tool {
    let tool: WebSearchTool
    let guardActor: ToolCallGuard
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "web_search"
    let description = "ONLY call when you need live, current, or external facts from the internet that you do not already know."

    @Generable
    struct Arguments {
        @Guide(description: "Concise web search query")
        let query: String
    }

    func call(arguments: Arguments) async throws -> String {
        await guardActor.execute(tool: tool, name: name, arguments: ["query": arguments.query], onEvent: onEvent)
    }
}

private struct FoundationFetchWebpageTool: Tool {
    let tool: FetchWebpageTool
    let guardActor: ToolCallGuard
    let onEvent: @Sendable (ChatEvent) -> Void

    let name = "fetch_webpage"
    let description = "Fetch and read the main text content of a webpage URL."

    @Generable
    struct Arguments {
        @Guide(description: "The http or https URL to fetch")
        let url: String
    }

    func call(arguments: Arguments) async throws -> String {
        await guardActor.execute(tool: tool, name: name, arguments: ["url": arguments.url], onEvent: onEvent)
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
        let segments: [Transcript.Segment] = [.text(.init(content: message.prompt))]
        switch message.role {
        case .system: self = .instructions(.init(segments: segments, toolDefinitions: []))
        case .user: self = .prompt(.init(segments: segments))
        case .assistant: self = .response(.init(assetIDs: [], segments: segments))
        }
    }
}
