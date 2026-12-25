import Foundation

/// Streamed events emitted by a `ChatService` during an agent turn.
enum ChatEvent: Sendable {
    case text(String)
    case toolStarted(ToolCallRecord)
    case toolFinished(id: String, result: String, isError: Bool)
}

/// Per-chat capability toggles controlled from the composer's Tools menu.
struct ToolOptions: Equatable, Sendable {
    var webSearch: Bool = false
    var dateTime: Bool = true
    var calculator: Bool = true
    var thinking: Bool = true

    var hasActiveOverride: Bool { webSearch || !thinking }
}

struct ToolParameter: Sendable {
    let name: String
    let type: String
    let description: String
    let required: Bool
}

/// A single capability that an LLM can invoke during a turn.
protocol AgentTool: Sendable {
    var name: String { get }
    var description: String { get }
    var parameters: [ToolParameter] { get }

    /// Short, user-facing description for the UI pill (e.g. `Searched "iOS 26"`).
    func summary(for arguments: [String: String]) -> String

    func execute(arguments: [String: String]) async throws -> String
}

extension AgentTool {
    /// OpenAI / Ollama / MLX-compatible JSON function schema.
    var toolSpec: [String: any Sendable] {
        var properties: [String: [String: any Sendable]] = [:]
        var required: [String] = []
        for param in parameters {
            properties[param.name] = [
                "type": param.type,
                "description": param.description,
            ]
            if param.required { required.append(param.name) }
        }
        return [
            "type": "function",
            "function": [
                "name": name,
                "description": description,
                "parameters": [
                    "type": "object",
                    "properties": properties,
                    "required": required,
                ] as [String: any Sendable],
            ] as [String: any Sendable],
        ]
    }
}

// MARK: - Built-in tools

struct CalculateTool: AgentTool {
    let name = "calculate"
    let description = "ONLY call when the user explicitly asks to compute an arithmetic or mathematical expression. Accepts pure numbers and math operators only (no units, currency symbols, or HH:MM clock times)."
    let parameters = [
        ToolParameter(name: "expression", type: "string", description: "A pure numeric math expression using +, -, *, /, %, ^, parentheses, sqrt, abs, sin, cos, tan, log, ln, pi, or e.", required: true),
    ]

    func summary(for arguments: [String: String]) -> String {
        let expr = arguments["expression"] ?? ""
        return expr.isEmpty ? "Calculated" : "Calculated \(expr)"
    }

    func execute(arguments: [String: String]) async throws -> String {
        let expr = arguments["expression"] ?? ""
        return try MathEvaluator.evaluate(expr)
    }
}

struct WebSearchTool: AgentTool {
    let settings: AppSettings
    let name = "web_search"
    let description = "ONLY call when you need up-to-date, live, or external facts from the internet that you do not already know."
    let parameters = [
        ToolParameter(name: "query", type: "string", description: "Concise web search query.", required: true),
    ]

    func summary(for arguments: [String: String]) -> String {
        let q = arguments["query"] ?? ""
        return q.isEmpty ? "Searched the web" : "Searched \"\(q)\""
    }

    func execute(arguments: [String: String]) async throws -> String {
        try await WebSearchService.search(query: arguments["query"] ?? "", settings: settings)
    }
}

struct FetchWebpageTool: AgentTool {
    let maxChars: Int
    let name = "fetch_webpage"
    let description = "Fetch and read the main text of a specific webpage URL (for example a link from web_search or pasted by the user)."
    let parameters = [
        ToolParameter(name: "url", type: "string", description: "The http or https URL to fetch.", required: true),
    ]

    init(maxChars: Int = 4500) {
        self.maxChars = maxChars
    }

    func summary(for arguments: [String: String]) -> String {
        let raw = arguments["url"] ?? ""
        let host = URL(string: raw)?.host ?? raw
        return host.isEmpty ? "Read webpage" : "Read \(host)"
    }

    func execute(arguments: [String: String]) async throws -> String {
        try await WebSearchService.fetchWebpage(urlString: arguments["url"] ?? "", maxChars: maxChars)
    }
}

enum ToolRegistry {
    static func currentDateTimeString(now: Date = Date()) -> String {
        let formatter = DateFormatter()
        formatter.dateStyle = .full
        formatter.timeStyle = .short
        let tz = TimeZone.current.identifier
        return "\(formatter.string(from: now)) (\(tz))"
    }

    static func activeTools(settings: AppSettings, options: ToolOptions) -> [any AgentTool] {
        var tools: [any AgentTool] = []
        if options.calculator { tools.append(CalculateTool()) }
        if options.webSearch {
            // Apple Foundation Models has an 8,192-token window; keep fetched pages tighter to avoid overflows.
            let pageLimit = settings.engine == .apple ? 2500 : 4500
            tools.append(WebSearchTool(settings: settings))
            tools.append(FetchWebpageTool(maxChars: pageLimit))
        }
        return tools
    }
}

/// Guards a single assistant turn against runaway or duplicate failing tool calls.
actor ToolCallGuard {
    static let maxCallsPerTurn = 8

    private var callCount = 0
    private var cachedResults: [String: (result: String, isError: Bool)] = [:]

    func execute(
        tool: (any AgentTool)?,
        name: String,
        arguments: [String: String],
        onEvent: @Sendable (ChatEvent) -> Void
    ) async -> String {
        let argsText = arguments.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value)" }.joined(separator: "\n")
        let key = "\(name)|\(argsText)"

        if let cached = cachedResults[key] {
            if cached.isError {
                return "This exact tool call already failed (\(cached.result)). Do not retry it; answer the user directly."
            }
            return cached.result
        }

        if callCount >= Self.maxCallsPerTurn {
            return "Tool call limit reached for this turn. Stop calling tools and answer the user directly."
        }
        callCount += 1

        let recordId = UUID().uuidString
        let summary = tool?.summary(for: arguments) ?? "Called \(name)"
        onEvent(.toolStarted(ToolCallRecord(id: recordId, name: name, summary: summary, arguments: argsText)))

        let result: String
        let isError: Bool
        if let tool {
            do {
                result = try await tool.execute(arguments: arguments)
                isError = false
            } catch {
                result = "Tool error: \(error.localizedDescription)"
                isError = true
            }
        } else {
            result = "Unknown tool: \(name)"
            isError = true
        }

        cachedResults[key] = (result, isError)
        onEvent(.toolFinished(id: recordId, result: result, isError: isError))
        return result
    }
}
