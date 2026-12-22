import XCTest
@testable import LocalLLMChat

final class ToolsTests: XCTestCase {
    func testMathEvaluatorBasicAndFunctions() throws {
        XCTAssertEqual(try MathEvaluator.evaluate("2 + 3 * 4"), "14")
        XCTAssertEqual(try MathEvaluator.evaluate("(2 + 3) * 4"), "20")
        XCTAssertEqual(try MathEvaluator.evaluate("2 ^ 10"), "1024")
        XCTAssertEqual(try MathEvaluator.evaluate("sqrt(144) + abs(-8)"), "20")
    }

    func testMathEvaluatorDivisionByZeroThrows() {
        XCTAssertThrowsError(try MathEvaluator.evaluate("10 / 0"))
    }

    func testExtractReadableTextStripsScriptsAndTags() {
        let html = """
        <html>
          <head><style>body { color: red; }</style><script>alert('x')</script></head>
          <body><h1>Hello &amp; Welcome</h1><p>First <b>paragraph</b>.</p></body>
        </html>
        """
        let text = WebSearchService.extractReadableText(from: html)
        XCTAssertFalse(text.contains("alert"))
        XCTAssertFalse(text.contains("color: red"))
        XCTAssertTrue(text.contains("Hello & Welcome"))
        XCTAssertTrue(text.contains("First paragraph."))
    }

    func testParseDuckDuckGoHTML() {
        let html = """
        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Farticle">Example Title</a>
        <a class="result__snippet">A concise &amp; helpful snippet.</a>
        """
        let results = WebSearchService.parseDuckDuckGoHTML(html)
        XCTAssertEqual(results.count, 1)
        XCTAssertEqual(results[0].title, "Example Title")
        XCTAssertEqual(results[0].url, "https://example.com/article")
        XCTAssertEqual(results[0].snippet, "A concise & helpful snippet.")
    }

    func testToolRegistryRespectsToolOptions() {
        let settings = AppSettings()
        let defaults = ToolRegistry.activeTools(settings: settings, options: ToolOptions()).map(\.name)
        XCTAssertEqual(defaults, ["get_current_datetime", "calculate"])

        let all = ToolRegistry.activeTools(settings: settings, options: ToolOptions(webSearch: true)).map(\.name)
        XCTAssertEqual(all, ["get_current_datetime", "calculate", "web_search", "fetch_webpage"])

        let none = ToolRegistry.activeTools(
            settings: settings,
            options: ToolOptions(webSearch: false, dateTime: false, calculator: false)
        ).map(\.name)
        XCTAssertTrue(none.isEmpty)
    }

    @MainActor
    func testWithSystemPromptCombinesCustomInstructionsAndWebHint() {
        let user = [Message(role: .user, content: "Hi")]
        let empty = ChatViewModel.withSystemPrompt(user, settings: AppSettings(), webEnabled: false)
        XCTAssertEqual(empty.count, 1)

        let settings = AppSettings(systemPrompt: "Be brief.")
        let withBoth = ChatViewModel.withSystemPrompt(user, settings: settings, webEnabled: true)
        XCTAssertEqual(withBoth.count, 2)
        XCTAssertEqual(withBoth.first?.role, .system)
        XCTAssertTrue(withBoth.first?.content.contains("Be brief.") == true)
        XCTAssertTrue(withBoth.first?.content.contains("web_search") == true)
    }
}
