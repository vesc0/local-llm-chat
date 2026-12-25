import Foundation
import MLX
import MLXLLM
import MLXVLM
import MLXLMCommon
import MLXHuggingFace
import HuggingFace
import Tokenizers

struct MLXChatService: ChatService {
    let modelId: String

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
                    try await MLXRuntime.shared.generate(
                        messages,
                        modelId: modelId,
                        tools: tools,
                        thinkingEnabled: thinkingEnabled
                    ) { event in
                        continuation.yield(event)
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }
}

/// Owns the loaded model. An actor because the container is expensive to build
/// and must not be torn down while inference is running.
actor MLXRuntime {
    static let shared = MLXRuntime()

    private static let maxToolRounds = 5

    private var container: ModelContainer?
    private var loadedModelId: String?

    func generate(
        _ messages: [Message],
        modelId: String,
        tools: [any AgentTool],
        thinkingEnabled: Bool,
        onEvent: @escaping @Sendable (ChatEvent) -> Void
    ) async throws {
        let container = try await load(modelId)
        let hasImages = messages.contains { ($0.attachments ?? []).contains { $0.type == .image } }
        let processing = hasImages ? UserInput.Processing(resize: CGSize(width: 512, height: 512)) : UserInput.Processing()
        var chatMessages = messages.map(\.mlxMessage)
        var toolSpecs: [ToolSpec]? = tools.isEmpty ? nil : tools.map(\.toolSpec)
        let additionalContext: [String: any Sendable]? = thinkingEnabled ? nil : ["enable_thinking": false]
        let guardActor = ToolCallGuard()
        let parameters = GenerateParameters(
            maxKVSize: 4096,
            kvBits: 4,
            temperature: 0.6
        )
        var needsFinalAnswer = false

        for _ in 0..<Self.maxToolRounds {
            try Task.checkCancellation()

            let input: LMInput
            do {
                input = try await container.prepare(input: UserInput(
                    chat: chatMessages,
                    processing: processing,
                    tools: toolSpecs,
                    additionalContext: additionalContext
                ))
            } catch {
                // Fall back cleanly if the model's Jinja chat template doesn't accept `tools`.
                guard toolSpecs != nil else { throw error }
                toolSpecs = nil
                input = try await container.prepare(input: UserInput(
                    chat: chatMessages,
                    processing: processing,
                    tools: nil,
                    additionalContext: additionalContext
                ))
            }

            var roundContent = ""
            var roundToolCalls: [ToolCall] = []

            for try await generation in try await container.generate(
                input: input, parameters: parameters
            ) {
                try Task.checkCancellation()
                switch generation {
                case .chunk(let text):
                    roundContent += text
                    onEvent(.text(text))
                case .toolCall(let call):
                    roundToolCalls.append(call)
                default:
                    break
                }
            }

            if roundToolCalls.isEmpty {
                needsFinalAnswer = false
                break
            }

            let assistantSummary = roundContent.isEmpty
                ? roundToolCalls.map { "Calling \($0.function.name)" }.joined(separator: ", ")
                : roundContent
            chatMessages.append(.assistant(assistantSummary))

            for call in roundToolCalls {
                try Task.checkCancellation()
                let args = call.function.arguments.mapValues(\.stringValue)
                let tool = tools.first { $0.name == call.function.name }
                let result = await guardActor.execute(
                    tool: tool,
                    name: call.function.name,
                    arguments: args,
                    onEvent: onEvent
                )
                chatMessages.append(Chat.Message(role: .tool, content: result))
            }
            needsFinalAnswer = true
        }

        // If we hit the tool-round cap while the model was still requesting tools,
        // run one final tool-free pass so the user always gets a complete reply.
        if needsFinalAnswer {
            try Task.checkCancellation()
            let input = try await container.prepare(input: UserInput(
                chat: chatMessages,
                processing: processing,
                tools: nil,
                additionalContext: additionalContext
            ))
            for try await generation in try await container.generate(
                input: input, parameters: parameters
            ) {
                try Task.checkCancellation()
                if case .chunk(let text) = generation {
                    onEvent(.text(text))
                }
            }
        }
        MLX.Memory.clearCache()
    }

    func unload() {
        container = nil
        loadedModelId = nil
        MLX.Memory.clearCache()
    }

    private func load(_ modelId: String) async throws -> ModelContainer {
        if let container, loadedModelId == modelId { return container }
        // Release the previous model first so two multi-GB models are never resident simultaneously.
        unload()
        MLX.Memory.cacheLimit = 20 * 1024 * 1024
        let container = try await #huggingFaceLoadModelContainer(
            configuration: ModelConfiguration(id: modelId)
        )
        self.container = container
        loadedModelId = modelId
        return container
    }
}

private extension Message {
    var mlxMessage: Chat.Message {
        switch role {
        case .user:
            let images: [UserInput.Image] = (attachments ?? []).compactMap { attachment in
                guard attachment.type == .image, let filename = attachment.filename else { return nil }
                return .url(AttachmentStore.shared.url(for: filename))
            }
            let text = prompt
            if images.isEmpty {
                return .user(text)
            }
            return .user(text.isEmpty ? "Describe this image." : text, images: images)
        case .assistant:
            return .assistant(content)
        case .system:
            return .system(content)
        }
    }
}

private extension JSONValue {
    var stringValue: String {
        switch self {
        case .string(let s): s
        case .int(let i): String(i)
        case .double(let d): String(d)
        case .bool(let b): String(b)
        default: ""
        }
    }
}
