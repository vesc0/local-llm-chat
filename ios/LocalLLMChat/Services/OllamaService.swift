import Foundation

struct OllamaModelInfo: Identifiable, Equatable, Sendable {
    var id: String { name }
    let name: String
    let parameterSize: String?
    let quantization: String?
    let capabilities: [String]

    var supportsTools: Bool { capabilities.contains("tools") }
    var supportsVision: Bool { capabilities.contains("vision") }
    var supportsThinking: Bool { capabilities.contains("thinking") }
}

struct OllamaService: ChatService {
    let host: URL
    let model: String

    private static let maxToolRounds = 5

    private static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = true
        config.timeoutIntervalForRequest = 30
        return URLSession(configuration: config)
    }()

    private static let discoverySession: URLSession = {
        let config = URLSessionConfiguration.default
        config.waitsForConnectivity = false
        config.timeoutIntervalForRequest = 5
        return URLSession(configuration: config)
    }()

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
                    var payload = await buildPayload(messages)
                    var includeTools = !tools.isEmpty
                    var sendThinkOff = !thinkingEnabled

                    for _ in 0..<Self.maxToolRounds {
                        let request = try makeChatRequest(
                            payload: payload,
                            tools: includeTools ? tools : [],
                            disableThinking: sendThinkOff
                        )
                        let (bytes, response) = try await Self.session.bytes(for: request)

                        // If the selected Ollama model doesn't support tools or `think`, retry cleanly without them.
                        if let http = response as? HTTPURLResponse, http.statusCode == 400, (includeTools || sendThinkOff) {
                            if includeTools {
                                includeTools = false
                            } else {
                                sendThinkOff = false
                            }
                            continue
                        }
                        try Self.validate(response)

                        var isThinking = false
                        var roundContent = ""
                        var roundToolCalls: [ToolCallChunk] = []

                        for try await line in bytes.lines {
                            try Task.checkCancellation()
                            guard let data = line.data(using: .utf8),
                                  let chunk = try? JSONDecoder().decode(StreamChunk.self, from: data)
                            else { continue }
                            let text = Self.render(chunk.message, isThinking: &isThinking)
                            if !text.isEmpty {
                                roundContent += text
                                continuation.yield(.text(text))
                            }
                            if let calls = chunk.message?.tool_calls, !calls.isEmpty {
                                roundToolCalls.append(contentsOf: calls)
                            }
                        }

                        if isThinking { continuation.yield(.text("\n</think>\n")) }
                        if roundToolCalls.isEmpty { break }

                        // Record assistant message with tool calls in the Ollama wire history.
                        let wireCalls: [[String: Any]] = roundToolCalls.map { call in
                            [
                                "function": [
                                    "name": call.function.name,
                                    "arguments": call.function.rawArguments,
                                ],
                            ]
                        }
                        payload.append([
                            "role": "assistant",
                            "content": roundContent,
                            "tool_calls": wireCalls,
                        ])

                        // Execute each requested tool and append its result.
                        for call in roundToolCalls {
                            try Task.checkCancellation()
                            let args = call.function.stringArguments
                            let tool = tools.first { $0.name == call.function.name }
                            let recordId = UUID().uuidString
                            let argsText = Self.formatArguments(args)
                            let summary = tool?.summary(for: args) ?? "Called \(call.function.name)"
                            continuation.yield(.toolStarted(ToolCallRecord(
                                id: recordId,
                                name: call.function.name,
                                summary: summary,
                                arguments: argsText
                            )))

                            let result: String
                            let isError: Bool
                            if let tool {
                                do {
                                    result = try await tool.execute(arguments: args)
                                    isError = false
                                } catch {
                                    result = "Tool error: \(error.localizedDescription)"
                                    isError = true
                                }
                            } else {
                                result = "Unknown tool: \(call.function.name)"
                                isError = true
                            }

                            continuation.yield(.toolFinished(id: recordId, result: result, isError: isError))
                            payload.append([
                                "role": "tool",
                                "content": result,
                            ])
                        }
                    }

                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    static func fetchModels(host: String) async throws -> [String] {
        guard let url = URL(string: host)?.appending(path: "api/tags") else {
            throw ChatServiceError.invalidHost(host)
        }
        let (data, response) = try await discoverySession.data(from: url)
        try validate(response)
        return try JSONDecoder().decode(TagsResponse.self, from: data).models.map(\.name)
    }

    /// Fetches all Ollama models along with parameter size, quantization, and capabilities (`tools`, `vision`, `thinking`).
    static func fetchModelDetails(host: String) async throws -> [OllamaModelInfo] {
        guard let base = URL(string: host) else { throw ChatServiceError.invalidHost(host) }
        let (data, response) = try await discoverySession.data(from: base.appending(path: "api/tags"))
        try validate(response)
        let tags = try JSONDecoder().decode(TagsResponse.self, from: data).models

        return await withTaskGroup(of: OllamaModelInfo.self) { group in
            for tag in tags {
                group.addTask {
                    let capabilities = await fetchCapabilities(base: base, modelName: tag.name)
                    return OllamaModelInfo(
                        name: tag.name,
                        parameterSize: tag.details?.parameter_size,
                        quantization: tag.details?.quantization_level,
                        capabilities: capabilities
                    )
                }
            }
            var infos: [OllamaModelInfo] = []
            for await info in group { infos.append(info) }
            let order = Dictionary(uniqueKeysWithValues: tags.enumerated().map { ($0.element.name, $0.offset) })
            return infos.sorted { (order[$0.name] ?? 0) < (order[$1.name] ?? 0) }
        }
    }

    private static func fetchCapabilities(base: URL, modelName: String) async -> [String] {
        var request = URLRequest(url: base.appending(path: "api/show"))
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try? JSONSerialization.data(withJSONObject: ["name": modelName])
        guard let (data, response) = try? await discoverySession.data(for: request),
              let http = response as? HTTPURLResponse, http.statusCode == 200,
              let decoded = try? JSONDecoder().decode(ShowResponse.self, from: data)
        else { return [] }
        return decoded.capabilities ?? []
    }

    // MARK: - Request

    private func buildPayload(_ messages: [Message]) async -> [[String: Any]] {
        var payload: [[String: Any]] = []
        for message in messages {
            var entry: [String: Any] = ["role": message.role.rawValue, "content": message.content]
            let images = await AttachmentStore.shared.base64Images(for: message.attachments ?? [])
            if !images.isEmpty { entry["images"] = images }
            payload.append(entry)
        }
        return payload
    }

    private func makeChatRequest(payload: [[String: Any]], tools: [any AgentTool], disableThinking: Bool) throws -> URLRequest {
        var request = URLRequest(url: host.appending(path: "api/chat"))
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")

        var body: [String: Any] = [
            "model": model,
            "messages": payload,
            "stream": true,
        ]
        if !tools.isEmpty {
            body["tools"] = tools.map(\.ollamaSchema)
        }
        if disableThinking {
            body["think"] = false
        }
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }

    private static func validate(_ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard http.statusCode == 200 else { throw ChatServiceError.server(http.statusCode) }
    }

    /// Wraps Ollama's separate `thinking` field in the `<think>` tags the UI parses.
    private static func render(_ message: MessageChunk?, isThinking: inout Bool) -> String {
        var out = ""
        if let thinking = message?.thinking, !thinking.isEmpty {
            if !isThinking { isThinking = true; out += "<think>\n" }
            out += thinking
        }
        if let content = message?.content, !content.isEmpty {
            if isThinking { isThinking = false; out += "\n</think>\n" }
            out += content
        }
        return out
    }

    private static func formatArguments(_ args: [String: String]) -> String {
        args.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value)" }.joined(separator: "\n")
    }

    // MARK: - Wire format

    private struct StreamChunk: Decodable { let message: MessageChunk? }
    private struct MessageChunk: Decodable {
        let content: String?
        let thinking: String?
        let tool_calls: [ToolCallChunk]?
    }
    private struct ToolCallChunk: Decodable {
        let function: FunctionChunk
    }
    private struct FunctionChunk: Decodable {
        let name: String
        let arguments: [String: AnyCodableValue]?

        var stringArguments: [String: String] {
            (arguments ?? [:]).mapValues(\.stringValue)
        }

        var rawArguments: [String: Any] {
            (arguments ?? [:]).mapValues(\.rawValue)
        }
    }
    private enum AnyCodableValue: Decodable {
        case string(String), int(Int), double(Double), bool(Bool), other

        init(from decoder: Decoder) throws {
            let c = try decoder.singleValueContainer()
            if let s = try? c.decode(String.self) { self = .string(s) }
            else if let b = try? c.decode(Bool.self) { self = .bool(b) }
            else if let i = try? c.decode(Int.self) { self = .int(i) }
            else if let d = try? c.decode(Double.self) { self = .double(d) }
            else { self = .other }
        }

        var stringValue: String {
            switch self {
            case .string(let s): s
            case .int(let i): String(i)
            case .double(let d): String(d)
            case .bool(let b): String(b)
            case .other: ""
            }
        }

        var rawValue: Any {
            switch self {
            case .string(let s): s
            case .int(let i): i
            case .double(let d): d
            case .bool(let b): b
            case .other: ""
            }
        }
    }
    private struct TagsResponse: Decodable {
        struct Details: Decodable {
            let parameter_size: String?
            let quantization_level: String?
        }
        struct Tag: Decodable {
            let name: String
            let details: Details?
        }
        let models: [Tag]
    }
    private struct ShowResponse: Decodable {
        let capabilities: [String]?
    }
}
