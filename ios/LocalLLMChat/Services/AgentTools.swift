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
    /// OpenAI / Ollama-compatible JSON function schema.
    var ollamaSchema: [String: Any] {
        var properties: [String: [String: Any]] = [:]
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
                ],
            ],
        ]
    }
}

// MARK: - Built-in tools

struct CurrentDateTimeTool: AgentTool {
    let name = "get_current_datetime"
    let description = "Get the user's current local date, time, day of the week, and timezone."
    let parameters: [ToolParameter] = []

    func summary(for arguments: [String: String]) -> String { "Checked date & time" }

    func execute(arguments: [String: String]) async throws -> String {
        let now = Date()
        let formatter = DateFormatter()
        formatter.dateStyle = .full
        formatter.timeStyle = .medium
        let iso = ISO8601DateFormatter()
        iso.timeZone = .current
        let tz = TimeZone.current.identifier
        return "\(formatter.string(from: now)) (\(tz), ISO: \(iso.string(from: now)))"
    }
}

struct CalculateTool: AgentTool {
    let name = "calculate"
    let description = "Evaluate a mathematical expression safely (supports +, -, *, /, %, ^, parentheses, sqrt, abs, sin, cos, tan, log, ln, pi, e)."
    let parameters = [
        ToolParameter(name: "expression", type: "string", description: "The math expression to evaluate, e.g. '(1250 * 0.18) + sqrt(144)'.", required: true),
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
    let description = "Search the internet for up-to-date information, news, facts, or documentation."
    let parameters = [
        ToolParameter(name: "query", type: "string", description: "The search query.", required: true),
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
    let name = "fetch_webpage"
    let description = "Fetch and read the main text content of a webpage URL."
    let parameters = [
        ToolParameter(name: "url", type: "string", description: "The http or https URL to fetch.", required: true),
    ]

    func summary(for arguments: [String: String]) -> String {
        let raw = arguments["url"] ?? ""
        let host = URL(string: raw)?.host ?? raw
        return host.isEmpty ? "Read webpage" : "Read \(host)"
    }

    func execute(arguments: [String: String]) async throws -> String {
        try await WebSearchService.fetchWebpage(urlString: arguments["url"] ?? "")
    }
}

enum ToolRegistry {
    static func activeTools(settings: AppSettings, options: ToolOptions) -> [any AgentTool] {
        var tools: [any AgentTool] = []
        if options.dateTime { tools.append(CurrentDateTimeTool()) }
        if options.calculator { tools.append(CalculateTool()) }
        if options.webSearch {
            tools.append(WebSearchTool(settings: settings))
            tools.append(FetchWebpageTool())
        }
        return tools
    }
}
