import Foundation

enum MessageRole: String, Codable, Sendable {
    case user, assistant, system
}

enum AttachmentType: String, Codable, Sendable {
    case image, pdf, text
}

struct Attachment: Identifiable, Codable, Equatable, Sendable {
    var id: String = UUID().uuidString
    var type: AttachmentType
    /// Name of the file inside the attachments directory (for images). Absolute paths are not
    /// stored because the sandbox container UUID changes between launches.
    var filename: String?
    /// User-facing name for attached documents (e.g. `Report.pdf`).
    var displayName: String?
    var extractedText: String?

    var label: String {
        if let displayName, !displayName.isEmpty { return displayName }
        switch type {
        case .image: return "Image"
        case .pdf: return "Document.pdf"
        case .text: return "Document.txt"
        }
    }

    private enum Keys: String, CodingKey { case id, type, filename, displayName, extractedText }
    private enum LegacyKeys: String, CodingKey { case url }

    init(
        id: String = UUID().uuidString,
        type: AttachmentType,
        filename: String? = nil,
        displayName: String? = nil,
        extractedText: String? = nil
    ) {
        self.id = id
        self.type = type
        self.filename = filename
        self.displayName = displayName
        self.extractedText = extractedText
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        id = try c.decode(String.self, forKey: .id)
        type = try c.decode(AttachmentType.self, forKey: .type)
        displayName = try c.decodeIfPresent(String.self, forKey: .displayName)
        extractedText = try c.decodeIfPresent(String.self, forKey: .extractedText)
        let legacy = try decoder.container(keyedBy: LegacyKeys.self)
        filename = try c.decodeIfPresent(String.self, forKey: .filename)
            ?? (try legacy.decodeIfPresent(URL.self, forKey: .url))?.lastPathComponent
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(id, forKey: .id)
        try c.encode(type, forKey: .type)
        try c.encodeIfPresent(filename, forKey: .filename)
        try c.encodeIfPresent(displayName, forKey: .displayName)
        try c.encodeIfPresent(extractedText, forKey: .extractedText)
    }
}

enum MessageSegmentKind: String, Codable, Sendable {
    case thought, toolCall, text
}

struct MessageSegment: Identifiable, Codable, Equatable, Sendable {
    var id: String = UUID().uuidString
    var kind: MessageSegmentKind
    var text: String = ""
    var startedAt: Date? = nil
    var duration: TimeInterval? = nil
    var toolCall: ToolCallRecord? = nil
}

struct ToolCallRecord: Identifiable, Codable, Equatable, Sendable {
    var id: String = UUID().uuidString
    var name: String
    var summary: String
    var arguments: String
    var result: String? = nil
    var isError: Bool = false

    var isRunning: Bool { result == nil }
}

struct Message: Identifiable, Codable, Equatable, Sendable {
    var id: String = UUID().uuidString
    var role: MessageRole
    var content: String
    var timestamp: Date = Date()
    var isStreaming: Bool = false
    var isCancelled: Bool = false
    var thoughtTime: TimeInterval? = nil
    var errorMessage: String? = nil
    var attachments: [Attachment]? = nil
    var toolCalls: [ToolCallRecord]? = nil
    var segments: [MessageSegment]? = nil
}

extension Message {
    /// The text sent to a model: the typed content followed by any attached documents.
    var prompt: String {
        let documents = (attachments ?? []).compactMap { attachment -> String? in
            guard let text = attachment.extractedText, !text.isEmpty else { return nil }
            if let name = attachment.displayName, !name.isEmpty {
                return "[\(name)]\n\(text)"
            }
            return text
        }
        guard !documents.isEmpty else { return content }
        // Avoid duplicating documents if a legacy saved message already embedded them in `content`.
        if content.contains("\n\nAttached documents:\n\n") || content.hasPrefix("Here are the attached documents:\n\n") {
            return content
        }
        let body = documents.joined(separator: "\n\n---\n\n")
        return content.isEmpty
            ? "Here are the attached documents:\n\n\(body)"
            : "\(content)\n\nAttached documents:\n\n\(body)"
    }

    /// User-visible text for display inside a user bubble (strips legacy embedded document dumps).
    var displayUserContent: String {
        guard role == .user,
              let attachments,
              attachments.contains(where: { $0.type != .image && !($0.extractedText ?? "").isEmpty })
        else { return content }

        if content.hasPrefix("Here are the attached documents:\n\n") {
            return ""
        }
        if let range = content.range(of: "\n\nAttached documents:\n\n") {
            return String(content[..<range.lowerBound])
        }
        return content
    }

    /// Plain answer text without reasoning traces (used for Copy and wire history).
    var answerText: String {
        if let segments, !segments.isEmpty {
            let texts = segments
                .filter { $0.kind == .text }
                .map { ThoughtParser.stripArtifacts($0.text).trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
            if !texts.isEmpty { return texts.joined(separator: "\n\n") }
        }
        return ThoughtParser.parse(content).answer
    }

    var allToolCalls: [ToolCallRecord] {
        if let segments, !segments.isEmpty {
            let fromSegments = segments.compactMap(\.toolCall)
            if !fromSegments.isEmpty { return fromSegments }
        }
        return toolCalls ?? []
    }

    mutating func appendStreamToken(_ token: String, now: Date = Date()) {
        content += token
        var list = segments ?? []
        if let last = list.last, last.kind == .text || (last.kind == .thought && last.duration == nil) {
            list[list.count - 1].text += token
        } else {
            list.append(MessageSegment(kind: .text, text: token, startedAt: now))
        }
        Self.normalizeTail(&list, now: now)
        segments = list

        if thoughtTime == nil,
           let duration = list.first(where: { $0.kind == .thought && $0.duration != nil })?.duration {
            thoughtTime = duration
        }
    }

    mutating func recordToolStarted(_ record: ToolCallRecord, now: Date = Date()) {
        var calls = toolCalls ?? []
        calls.append(record)
        toolCalls = calls

        var list = segments ?? []
        Self.closeTailForTool(&list, now: now)
        list.append(MessageSegment(kind: .toolCall, toolCall: record))
        segments = list
    }

    mutating func recordToolFinished(id: String, result: String, isError: Bool) {
        if var calls = toolCalls, let idx = calls.firstIndex(where: { $0.id == id }) {
            calls[idx].result = result
            calls[idx].isError = isError
            toolCalls = calls
        }
        if var list = segments, let idx = list.firstIndex(where: { $0.toolCall?.id == id }) {
            list[idx].toolCall?.result = result
            list[idx].toolCall?.isError = isError
            segments = list
        }
    }

    mutating func finishStreaming(now: Date = Date()) {
        isStreaming = false
        guard var list = segments, !list.isEmpty else { return }
        Self.normalizeTail(&list, now: now)
        for idx in list.indices.reversed() {
            switch list[idx].kind {
            case .thought:
                let cleaned = ThoughtParser.stripArtifacts(list[idx].text)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if cleaned.isEmpty {
                    list.remove(at: idx)
                } else {
                    list[idx].text = cleaned
                    if list[idx].duration == nil {
                        let start = list[idx].startedAt ?? now
                        list[idx].duration = max(0, now.timeIntervalSince(start))
                    }
                }
            case .text:
                let cleaned = ThoughtParser.stripArtifacts(list[idx].text)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if cleaned.isEmpty {
                    list.remove(at: idx)
                } else {
                    list[idx].text = cleaned
                }
            case .toolCall:
                break
            }
        }
        segments = list
    }

    private static func closeTailForTool(_ list: inout [MessageSegment], now: Date) {
        normalizeTail(&list, now: now)
        guard let last = list.last else { return }
        switch last.kind {
        case .thought where last.duration == nil:
            let cleaned = ThoughtParser.stripArtifacts(last.text).trimmingCharacters(in: .whitespacesAndNewlines)
            if cleaned.isEmpty {
                list.removeLast()
            } else {
                let start = last.startedAt ?? now
                list[list.count - 1].text = cleaned
                list[list.count - 1].duration = max(0, now.timeIntervalSince(start))
            }
        case .text:
            let cleaned = ThoughtParser.stripArtifacts(last.text).trimmingCharacters(in: .whitespacesAndNewlines)
            if cleaned.isEmpty {
                list.removeLast()
            } else {
                list[list.count - 1].text = cleaned
            }
        default:
            break
        }
    }

    private static func normalizeTail(_ list: inout [MessageSegment], now: Date) {
        while !list.isEmpty {
            let idx = list.count - 1
            var current = list[idx]

            let stripped = ThoughtParser.stripArtifacts(current.text)
            if stripped != current.text {
                current.text = stripped
                list[idx] = current
            }

            if current.kind == .text {
                if let openRange = ThoughtParser.firstOpenTagRange(in: current.text) {
                    let before = String(current.text[..<openRange.lowerBound])
                    let after = String(current.text[openRange.upperBound...])
                    list.removeLast()
                    if !before.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        list.append(MessageSegment(kind: .text, text: before, startedAt: current.startedAt))
                    }
                    list.append(MessageSegment(kind: .thought, text: after, startedAt: now))
                    continue
                }
                if let closeRange = ThoughtParser.firstCloseTagRange(in: current.text) {
                    let before = String(current.text[..<closeRange.lowerBound])
                        .trimmingCharacters(in: .whitespacesAndNewlines)
                    let after = trimLeadingNewlines(String(current.text[closeRange.upperBound...]))
                    let start = current.startedAt ?? now
                    list.removeLast()
                    if !before.isEmpty {
                        list.append(MessageSegment(
                            kind: .thought,
                            text: before,
                            startedAt: start,
                            duration: max(0, now.timeIntervalSince(start))
                        ))
                    }
                    if !after.isEmpty {
                        list.append(MessageSegment(kind: .text, text: after, startedAt: now))
                        continue
                    }
                    break
                }
                break
            } else if current.kind == .thought && current.duration == nil {
                if let closeRange = ThoughtParser.firstCloseTagRange(in: current.text) {
                    let before = String(current.text[..<closeRange.lowerBound])
                        .trimmingCharacters(in: .whitespacesAndNewlines)
                    let after = trimLeadingNewlines(String(current.text[closeRange.upperBound...]))
                    let start = current.startedAt ?? now
                    list.removeLast()
                    if !before.isEmpty {
                        list.append(MessageSegment(
                            kind: .thought,
                            text: before,
                            startedAt: start,
                            duration: max(0, now.timeIntervalSince(start))
                        ))
                    }
                    if !after.isEmpty {
                        list.append(MessageSegment(kind: .text, text: after, startedAt: now))
                        continue
                    }
                    break
                }
                break
            } else {
                break
            }
        }
    }

    private static func trimLeadingNewlines(_ s: String) -> String {
        String(s.drop(while: { $0 == "\n" || $0 == "\r" }))
    }
}

struct Conversation: Identifiable, Codable, Equatable, Sendable {
    var id: String = UUID().uuidString
    var title: String
    var messages: [Message]
    var createdAt: Date = Date()
    var updatedAt: Date = Date()
    var model: String

    var attachmentFilenames: [String] {
        messages.flatMap { $0.attachments ?? [] }
            .filter { $0.type == .image }
            .compactMap(\.filename)
    }
}

enum ThemeMode: String, Codable, CaseIterable, Sendable {
    case dark = "Dark", light = "Light", auto = "Auto"
}

enum InferenceEngine: String, Codable, CaseIterable, Sendable {
    case ollama = "Ollama (Network)"
    case mlx = "MLX-Swift (Local)"
    case apple = "Apple Intelligence"

    var label: String {
        switch self {
        case .ollama: "Ollama"
        case .mlx: "MLX"
        case .apple: "Apple"
        }
    }
}

enum WebSearchProvider: String, Codable, CaseIterable, Sendable {
    case duckDuckGo = "DuckDuckGo"
    case searxng = "SearXNG"
    case tavily = "Tavily"
    case brave = "Brave"

    var label: String { rawValue }
}

extension AppSettings {
    /// The active model's short name, without its Hugging Face namespace.
    /// `nil` when no model is selected.
    var activeModelName: String? {
        let id = switch engine {
        case .ollama: selectedModel
        case .mlx: localModelName
        case .apple: "Apple Foundation Model"
        }
        guard !id.isEmpty else { return nil }
        return id.components(separatedBy: "/").last
    }
}

struct AppSettings: Codable, Equatable, Sendable {
    var ollamaHost: String = ""
    var selectedModel: String = ""
    var localModelName: String = ""
    var engine: InferenceEngine = .mlx
    var themeMode: ThemeMode = .auto
    var systemPrompt: String = ""
    var webSearchProvider: WebSearchProvider = .duckDuckGo
    var searxngUrl: String = ""
    var webSearchApiKey: String = ""

    private enum CodingKeys: String, CodingKey {
        case ollamaHost, selectedModel, localModelName, engine, themeMode
        case systemPrompt, webSearchProvider, searxngUrl, webSearchApiKey
    }

    init(
        ollamaHost: String = "",
        selectedModel: String = "",
        localModelName: String = "",
        engine: InferenceEngine = .mlx,
        themeMode: ThemeMode = .auto,
        systemPrompt: String = "",
        webSearchProvider: WebSearchProvider = .duckDuckGo,
        searxngUrl: String = "",
        webSearchApiKey: String = ""
    ) {
        self.ollamaHost = ollamaHost
        self.selectedModel = selectedModel
        self.localModelName = localModelName
        self.engine = engine
        self.themeMode = themeMode
        self.systemPrompt = systemPrompt
        self.webSearchProvider = webSearchProvider
        self.searxngUrl = searxngUrl
        self.webSearchApiKey = webSearchApiKey
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ollamaHost = try c.decodeIfPresent(String.self, forKey: .ollamaHost) ?? ""
        selectedModel = try c.decodeIfPresent(String.self, forKey: .selectedModel) ?? ""
        localModelName = try c.decodeIfPresent(String.self, forKey: .localModelName) ?? ""
        engine = try c.decodeIfPresent(InferenceEngine.self, forKey: .engine) ?? .mlx
        themeMode = try c.decodeIfPresent(ThemeMode.self, forKey: .themeMode) ?? .auto
        systemPrompt = try c.decodeIfPresent(String.self, forKey: .systemPrompt) ?? ""
        webSearchProvider = try c.decodeIfPresent(WebSearchProvider.self, forKey: .webSearchProvider) ?? .duckDuckGo
        searxngUrl = try c.decodeIfPresent(String.self, forKey: .searxngUrl) ?? ""
        webSearchApiKey = try c.decodeIfPresent(String.self, forKey: .webSearchApiKey) ?? ""
    }
}
