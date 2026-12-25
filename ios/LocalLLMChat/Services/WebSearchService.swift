import Foundation

/// Handles web search across multiple providers and clean webpage text extraction.
enum WebSearchService {
    struct SearchResult: Sendable {
        let title: String
        let url: String
        let snippet: String
    }

    enum SearchError: LocalizedError {
        case invalidURL(String)
        case missingConfiguration(String)
        case httpError(Int)

        var errorDescription: String? {
            switch self {
            case .invalidURL(let url): "Invalid URL: \(url)"
            case .missingConfiguration(let msg): msg
            case .httpError(let code): "Request failed with HTTP \(code)"
            }
        }
    }

    private static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 12
        config.timeoutIntervalForResource = 15
        return URLSession(configuration: config)
    }()

    private static let userAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    // MARK: - Search

    static func search(query: String, settings: AppSettings) async throws -> String {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "Empty search query." }

        let results: [SearchResult] = switch settings.webSearchProvider {
        case .duckDuckGo:
            try await searchDuckDuckGo(query: trimmed)
        case .searxng:
            try await searchSearXNG(query: trimmed, baseUrl: settings.searxngUrl)
        case .tavily:
            try await searchTavily(query: trimmed, apiKey: settings.webSearchApiKey)
        case .brave:
            try await searchBrave(query: trimmed, apiKey: settings.webSearchApiKey)
        }

        guard !results.isEmpty else { return "No web search results found for \"\(trimmed)\"." }

        return results.prefix(5).enumerated().map { index, item in
            let snippet = item.snippet.isEmpty ? "" : "\n\(item.snippet)"
            return "\(index + 1). \(item.title)\nURL: \(item.url)\(snippet)"
        }.joined(separator: "\n\n")
    }

    private static func searchDuckDuckGo(query: String) async throws -> [SearchResult] {
        var components = URLComponents(string: "https://html.duckduckgo.com/html/")!
        components.queryItems = [URLQueryItem(name: "q", value: query)]
        guard let url = components.url else { throw SearchError.invalidURL(query) }

        var request = URLRequest(url: url)
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        let (data, response) = try await session.data(for: request)
        try validate(response)
        let html = String(decoding: data, as: UTF8.self)
        return parseDuckDuckGoHTML(html)
    }

    static func parseDuckDuckGoHTML(_ html: String) -> [SearchResult] {
        let linkPattern = #"<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)</a>"#
        let snippetPattern = #"<a[^>]*class="result__snippet"[^>]*>([\s\S]*?)</a>"#

        guard let linkRegex = try? NSRegularExpression(pattern: linkPattern, options: .caseInsensitive),
              let snippetRegex = try? NSRegularExpression(pattern: snippetPattern, options: .caseInsensitive)
        else { return [] }

        let ns = html as NSString
        let range = NSRange(location: 0, length: ns.length)
        let linkMatches = linkRegex.matches(in: html, range: range)
        let snippetMatches = snippetRegex.matches(in: html, range: range)

        var results: [SearchResult] = []
        for (i, match) in linkMatches.prefix(6).enumerated() {
            let rawHref = decodeHTMLEntities(ns.substring(with: match.range(at: 1)))
            let url = unwrapDuckDuckGoURL(rawHref)
            let title = cleanHTMLFragment(ns.substring(with: match.range(at: 2)))
            let snippet = i < snippetMatches.count
                ? cleanHTMLFragment(ns.substring(with: snippetMatches[i].range(at: 1)))
                : ""
            if !title.isEmpty && !url.isEmpty {
                results.append(SearchResult(title: title, url: url, snippet: snippet))
            }
        }
        return results
    }

    private static func unwrapDuckDuckGoURL(_ href: String) -> String {
        let normalized = href.hasPrefix("//") ? "https:" + href : href
        guard let components = URLComponents(string: normalized),
              let uddg = components.queryItems?.first(where: { $0.name == "uddg" })?.value
        else { return normalized }
        return uddg
    }

    private static func searchSearXNG(query: String, baseUrl: String) async throws -> [SearchResult] {
        let trimmedBase = baseUrl.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !trimmedBase.isEmpty else {
            throw SearchError.missingConfiguration("Set your SearXNG server URL in Settings › Tools & Instructions.")
        }
        var components = URLComponents(string: "\(trimmedBase)/search")
        components?.queryItems = [
            URLQueryItem(name: "q", value: query),
            URLQueryItem(name: "format", value: "json"),
        ]
        guard let url = components?.url else { throw SearchError.invalidURL(trimmedBase) }

        let (data, response) = try await session.data(from: url)
        try validate(response)
        struct Payload: Decodable {
            struct Item: Decodable { let title: String?; let url: String?; let content: String? }
            let results: [Item]
        }
        let decoded = try JSONDecoder().decode(Payload.self, from: data)
        return decoded.results.prefix(5).compactMap { item in
            guard let title = item.title, let url = item.url else { return nil }
            return SearchResult(title: title, url: url, snippet: item.content ?? "")
        }
    }

    private static func searchTavily(query: String, apiKey: String) async throws -> [SearchResult] {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            throw SearchError.missingConfiguration("Enter your Tavily API key in Settings › Tools & Instructions.")
        }
        var request = URLRequest(url: URL(string: "https://api.tavily.com/search")!)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "api_key": key,
            "query": query,
            "max_results": 5,
        ])
        let (data, response) = try await session.data(for: request)
        try validate(response)
        struct Payload: Decodable {
            struct Item: Decodable { let title: String?; let url: String?; let content: String? }
            let results: [Item]
        }
        let decoded = try JSONDecoder().decode(Payload.self, from: data)
        return decoded.results.compactMap { item in
            guard let title = item.title, let url = item.url else { return nil }
            return SearchResult(title: title, url: url, snippet: item.content ?? "")
        }
    }

    private static func searchBrave(query: String, apiKey: String) async throws -> [SearchResult] {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            throw SearchError.missingConfiguration("Enter your Brave Search API key in Settings › Tools & Instructions.")
        }
        var components = URLComponents(string: "https://api.search.brave.com/res/v1/web/search")!
        components.queryItems = [
            URLQueryItem(name: "q", value: query),
            URLQueryItem(name: "count", value: "5"),
        ]
        var request = URLRequest(url: components.url!)
        request.setValue(key, forHTTPHeaderField: "X-Subscription-Token")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, response) = try await session.data(for: request)
        try validate(response)
        struct Payload: Decodable {
            struct Web: Decodable {
                struct Item: Decodable { let title: String?; let url: String?; let description: String? }
                let results: [Item]
            }
            let web: Web?
        }
        let decoded = try JSONDecoder().decode(Payload.self, from: data)
        return (decoded.web?.results ?? []).compactMap { item in
            guard let title = item.title, let url = item.url else { return nil }
            return SearchResult(title: title, url: url, snippet: cleanHTMLFragment(item.description ?? ""))
        }
    }

    // MARK: - Webpage fetch

    static func fetchWebpage(urlString: String, maxChars: Int = 4500) async throws -> String {
        var trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty, !trimmed.contains("://") {
            trimmed = "https://" + trimmed
        }
        guard let url = URL(string: trimmed),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else { throw SearchError.invalidURL(urlString) }

        var request = URLRequest(url: url)
        request.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        let (data, response) = try await session.data(for: request)
        try validate(response)

        let raw = String(decoding: data, as: UTF8.self)
        let text = extractReadableText(from: raw)
        guard !text.isEmpty else { return "The page at \(trimmed) contained no readable text." }

        if text.count > maxChars {
            return String(text.prefix(maxChars)) + "\n\n[Truncated]"
        }
        return text
    }

    static func extractReadableText(from html: String) -> String {
        // Prefer <main> or <article> when present and substantial so site chrome/nav menus don't eat the token budget.
        let title = firstTagInnerText(in: html, tag: "title")
        let focused: String = {
            for tag in ["main", "article"] {
                if let body = firstTagInnerHTML(in: html, tag: tag) {
                    let candidate = stripAndNormalize(body)
                    if candidate.count >= 200 { return candidate }
                }
            }
            return stripAndNormalize(html)
        }()

        if let title, !title.isEmpty, !focused.hasPrefix(title) {
            return "\(title)\n\n\(focused)"
        }
        return focused
    }

    private static func stripAndNormalize(_ html: String) -> String {
        var cleaned = html
        let stripBlocks = [
            #"<script\b[^>]*>[\s\S]*?</script>"#,
            #"<style\b[^>]*>[\s\S]*?</style>"#,
            #"<noscript\b[^>]*>[\s\S]*?</noscript>"#,
            #"<svg\b[^>]*>[\s\S]*?</svg>"#,
            #"<nav\b[^>]*>[\s\S]*?</nav>"#,
            #"<header\b[^>]*>[\s\S]*?</header>"#,
            #"<footer\b[^>]*>[\s\S]*?</footer>"#,
            #"<aside\b[^>]*>[\s\S]*?</aside>"#,
            #"<form\b[^>]*>[\s\S]*?</form>"#,
            #"<select\b[^>]*>[\s\S]*?</select>"#,
            #"<!--[\s\S]*?-->"#,
        ]
        for pattern in stripBlocks {
            cleaned = cleaned.replacingOccurrences(of: pattern, with: " ", options: [.regularExpression, .caseInsensitive])
        }
        cleaned = cleaned.replacingOccurrences(
            of: #"</?(?:p|div|br|li|h[1-6]|tr|section|article)\b[^>]*>"#,
            with: "\n",
            options: [.regularExpression, .caseInsensitive]
        )
        cleaned = cleaned.replacingOccurrences(of: #"<[^>]+>"#, with: " ", options: .regularExpression)
        cleaned = decodeHTMLEntities(cleaned)

        let lines = cleaned
            .components(separatedBy: .newlines)
            .map { $0.replacingOccurrences(of: #"[ \t]+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
        return lines.joined(separator: "\n")
    }

    private static func firstTagInnerHTML(in html: String, tag: String) -> String? {
        let pattern = "<\(tag)\\b[^>]*>([\\s\\S]*?)</\(tag)>"
        guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive) else { return nil }
        let ns = html as NSString
        guard let match = regex.firstMatch(in: html, range: NSRange(location: 0, length: ns.length)) else { return nil }
        return ns.substring(with: match.range(at: 1))
    }

    private static func firstTagInnerText(in html: String, tag: String) -> String? {
        guard let inner = firstTagInnerHTML(in: html, tag: tag) else { return nil }
        let cleaned = cleanHTMLFragment(inner)
        return cleaned.isEmpty ? nil : cleaned
    }

    private static func cleanHTMLFragment(_ html: String) -> String {
        let stripped = html.replacingOccurrences(of: #"<[^>]+>"#, with: "", options: .regularExpression)
        return decodeHTMLEntities(stripped)
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func decodeHTMLEntities(_ text: String) -> String {
        var out = text
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&deg;", with: "°")
            .replacingOccurrences(of: "&middot;", with: "·")
            .replacingOccurrences(of: "&copy;", with: "©")
            .replacingOccurrences(of: "&reg;", with: "®")
            .replacingOccurrences(of: "&trade;", with: "™")
            .replacingOccurrences(of: "&ndash;", with: "–")
            .replacingOccurrences(of: "&mdash;", with: "—")
            .replacingOccurrences(of: "&hellip;", with: "…")
            .replacingOccurrences(of: "&lsquo;", with: "‘")
            .replacingOccurrences(of: "&rsquo;", with: "’")
            .replacingOccurrences(of: "&ldquo;", with: "“")
            .replacingOccurrences(of: "&rdquo;", with: "”")

        // Decode numeric entities like &#x27;, &#8217;, &#xB0;
        guard let regex = try? NSRegularExpression(pattern: #"&#(x[0-9a-fA-F]+|\d+);"#) else { return out }
        let ns = out as NSString
        let matches = regex.matches(in: out, range: NSRange(location: 0, length: ns.length))
        for match in matches.reversed() {
            let token = ns.substring(with: match.range(at: 1))
            let codePoint: UInt32? = token.hasPrefix("x") || token.hasPrefix("X")
                ? UInt32(token.dropFirst(), radix: 16)
                : UInt32(token, radix: 10)
            if let cp = codePoint, let scalar = UnicodeScalar(cp) {
                out = (out as NSString).replacingCharacters(in: match.range, with: String(scalar))
            }
        }
        return out
    }

    private static func validate(_ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard (200..<300).contains(http.statusCode) else { throw SearchError.httpError(http.statusCode) }
    }
}
