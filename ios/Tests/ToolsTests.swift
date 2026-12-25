import XCTest
@testable import LocalLLMChat

final class ToolsTests: XCTestCase {
    func testMathEvaluatorBasicAndFunctions() throws {
        XCTAssertEqual(try MathEvaluator.evaluate("2 + 3 * 4"), "14")
        XCTAssertEqual(try MathEvaluator.evaluate("(2 + 3) * 4"), "20")
        XCTAssertEqual(try MathEvaluator.evaluate("2 ^ 10"), "1024")
        XCTAssertEqual(try MathEvaluator.evaluate("sqrt(144) + abs(-8)"), "20")
        XCTAssertEqual(try MathEvaluator.evaluate("1,250 * 2"), "2500")
    }

    func testMathEvaluatorDivisionByZeroThrows() {
        XCTAssertThrowsError(try MathEvaluator.evaluate("10 / 0"))
    }

    func testExtractReadableTextStripsNavScriptsAndDecodesEntities() {
        let html = """
        <html>
          <head><title>Store &amp; Prices</title><style>body { color: red; }</style><script>alert('x')</script></head>
          <body>
            <header><nav>Menu Item 1 Menu Item 2 Sidebar</nav></header>
            <main>
              <h1>Today&#x27;s Special &#xB0;C</h1>
              <p>This is the real article content that is long enough to be preferred over site chrome and navigation menus, giving the model clean product details and prices without wasting context tokens on repetitive category sidebars.</p>
            </main>
            <footer>Copyright notice</footer>
          </body>
        </html>
        """
        let text = WebSearchService.extractReadableText(from: html)
        XCTAssertFalse(text.contains("alert"))
        XCTAssertFalse(text.contains("Menu Item"))
        XCTAssertFalse(text.contains("Copyright notice"))
        XCTAssertTrue(text.contains("Store & Prices"))
        XCTAssertTrue(text.contains("Today's Special °C"))
        XCTAssertTrue(text.contains("real article content"))
    }

    func testParseDuckDuckGoHTML() {
        let html = """
        <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Farticle">Example Title</a>
        <a class="result__snippet">Today&#x27;s concise &amp; helpful snippet.</a>
        """
        let results = WebSearchService.parseDuckDuckGoHTML(html)
        XCTAssertEqual(results.count, 1)
        XCTAssertEqual(results[0].title, "Example Title")
        XCTAssertEqual(results[0].url, "https://example.com/article")
        XCTAssertEqual(results[0].snippet, "Today's concise & helpful snippet.")
    }

    func testThoughtParserHandlesImplicitOpeningThinkBlock() {
        let raw = "Thinking Process:\n1. Analyze input\n</think>\n\nHello there!"
        let parsed = ThoughtParser.parse(raw)
        XCTAssertEqual(parsed.thought, "Thinking Process:\n1. Analyze input")
        XCTAssertEqual(parsed.answer, "Hello there!")
    }

    func testThoughtParserHandlesMultiRoundClosingThinkBlocks() {
        let raw = "Round 1 thought\n</think>\n\nRound 2 thought\n</think>\n\nFinal answer."
        let parsed = ThoughtParser.parse(raw)
        XCTAssertTrue(parsed.thought?.contains("Round 1 thought") == true)
        XCTAssertTrue(parsed.thought?.contains("Round 2 thought") == true)
        XCTAssertFalse(parsed.thought?.contains("</think>") == true)
        XCTAssertEqual(parsed.answer, "Final answer.")
    }

    func testToolRegistryRespectsToolOptions() {
        let settings = AppSettings()
        let defaults = ToolRegistry.activeTools(settings: settings, options: ToolOptions()).map(\.name)
        XCTAssertEqual(defaults, ["calculate"])

        let all = ToolRegistry.activeTools(settings: settings, options: ToolOptions(webSearch: true)).map(\.name)
        XCTAssertEqual(all, ["calculate", "web_search", "fetch_webpage"])

        let none = ToolRegistry.activeTools(
            settings: settings,
            options: ToolOptions(webSearch: false, dateTime: false, calculator: false)
        ).map(\.name)
        XCTAssertTrue(none.isEmpty)
    }

    @MainActor
    func testPrepareHistoryIncludesDateTimeAndCompactToolResults() {
        let priorAssistant = Message(
            role: .assistant,
            content: "Thinking...\n</think>\n\nIt costs 377.99 RSD.",
            toolCalls: [
                ToolCallRecord(name: "web_search", summary: "Searched \"price\"", arguments: "query: price", result: "Cenoteka: 377.99 RSD"),
            ]
        )
        let messages = [
            Message(role: .user, content: "price?"),
            priorAssistant,
            Message(role: .user, content: "for 2?"),
        ]
        let settings = AppSettings(systemPrompt: "Be brief.")
        let prepared = ChatViewModel.prepareHistory(messages, settings: settings, options: ToolOptions(webSearch: true))

        XCTAssertEqual(prepared.first?.role, .system)
        XCTAssertTrue(prepared.first?.content.contains("Be brief.") == true)
        XCTAssertTrue(prepared.first?.content.contains("Current local date and time:") == true)
        XCTAssertTrue(prepared.first?.content.contains("without calling tools") == true)

        let assistantWire = prepared[2].content
        XCTAssertFalse(assistantWire.contains("Thinking..."))
        XCTAssertTrue(assistantWire.contains("Cenoteka: 377.99 RSD"))
        XCTAssertTrue(assistantWire.contains("It costs 377.99 RSD."))
    }

    func testThoughtParserStripsChannelArtifacts() {
        let raw = "Reasoning\n</think>\n<channel|>Hello there!"
        let parsed = ThoughtParser.parse(raw)
        XCTAssertEqual(parsed.thought, "Reasoning")
        XCTAssertEqual(parsed.answer, "Hello there!")
    }

    func testChronologicalSegmentsOrderThoughtToolsAndText() {
        let t0 = Date(timeIntervalSince1970: 100)
        var msg = Message(role: .assistant, content: "", timestamp: t0, isStreaming: true)

        // Split `<think>` across chunks
        msg.appendStreamToken("<th", now: t0)
        msg.appendStreamToken("ink>\nPlan step 1\n</th", now: t0.addingTimeInterval(2))
        msg.appendStreamToken("ink>\n", now: t0.addingTimeInterval(3))

        let call = ToolCallRecord(id: "c1", name: "calculate", summary: "Calculated 2+2", arguments: "expression: 2+2")
        msg.recordToolStarted(call, now: t0.addingTimeInterval(4))
        msg.recordToolFinished(id: "c1", result: "4", isError: false)

        // Second thinking round (implicit opener + `<channel|>` artifact)
        msg.appendStreamToken("Now double-check 4", now: t0.addingTimeInterval(5))
        msg.appendStreamToken("\n</think>\n<channel|>The answer is 4.", now: t0.addingTimeInterval(7))
        msg.finishStreaming(now: t0.addingTimeInterval(8))

        let segs = msg.segments ?? []
        XCTAssertEqual(segs.map(\.kind), [.thought, .toolCall, .thought, .text])
        XCTAssertEqual(segs[0].text, "Plan step 1")
        XCTAssertEqual(segs[0].duration ?? -1, 1.0, accuracy: 0.01)
        XCTAssertEqual(segs[1].toolCall?.result, "4")
        XCTAssertEqual(segs[2].text, "Now double-check 4")
        XCTAssertEqual(segs[2].duration ?? -1, 2.0, accuracy: 0.01)
        XCTAssertEqual(segs[3].text, "The answer is 4.")
        XCTAssertEqual(msg.answerText, "The answer is 4.")
    }

    func testDocumentAttachmentKeptOutOfBubbleButIncludedInWirePrompt() {
        let doc = Attachment(type: .pdf, displayName: "Notes.pdf", extractedText: "Secret PDF content")
        let msg = Message(role: .user, content: "Summarize this", attachments: [doc])
        XCTAssertEqual(msg.displayUserContent, "Summarize this")
        XCTAssertTrue(msg.prompt.contains("[Notes.pdf]"))
        XCTAssertTrue(msg.prompt.contains("Secret PDF content"))

        // Legacy saved message with embedded document text still hides the dump in the bubble.
        let legacy = Message(
            role: .user,
            content: "Summarize this\n\nAttached documents:\n\nSecret PDF content",
            attachments: [doc]
        )
        XCTAssertEqual(legacy.displayUserContent, "Summarize this")
    }
}
