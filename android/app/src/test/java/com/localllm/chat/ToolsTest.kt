package com.localllm.chat

import com.localllm.chat.models.AppSettings
import com.localllm.chat.models.Attachment
import com.localllm.chat.models.AttachmentType
import com.localllm.chat.models.InferenceEngine
import com.localllm.chat.models.Message
import com.localllm.chat.models.MessageSegmentKind
import com.localllm.chat.models.Role
import com.localllm.chat.models.ThoughtParser
import com.localllm.chat.models.ToolCallRecord
import com.localllm.chat.models.answerText
import com.localllm.chat.models.appendStreamToken
import com.localllm.chat.models.finishStreaming
import com.localllm.chat.models.prompt
import com.localllm.chat.models.recordToolFinished
import com.localllm.chat.models.recordToolStarted
import com.localllm.chat.services.MathEvaluator
import com.localllm.chat.services.ToolOptions
import com.localllm.chat.services.ToolRegistry
import com.localllm.chat.services.WebSearchService
import com.localllm.chat.ui.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsTest {
    @Test
    fun mathEvaluatorBasicAndFunctions() {
        assertEquals("14", MathEvaluator.evaluate("2 + 3 * 4"))
        assertEquals("20", MathEvaluator.evaluate("(2 + 3) * 4"))
        assertEquals("1024", MathEvaluator.evaluate("2 ^ 10"))
        assertEquals("20", MathEvaluator.evaluate("sqrt(144) + abs(-8)"))
        assertEquals("2500", MathEvaluator.evaluate("1,250 * 2"))
    }

    @Test
    fun mathEvaluatorDivisionByZeroThrows() {
        assertThrows(IllegalStateException::class.java) {
            MathEvaluator.evaluate("10 / 0")
        }
    }

    @Test
    fun extractReadableTextStripsNavScriptsAndDecodesEntities() {
        val html = """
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
        """.trimIndent()
        val text = WebSearchService.extractReadableText(html)
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("Menu Item"))
        assertFalse(text.contains("Copyright notice"))
        assertTrue(text.contains("Store & Prices"))
        assertTrue(text.contains("Today's Special °C"))
        assertTrue(text.contains("real article content"))
    }

    @Test
    fun parseDuckDuckGoHtml() {
        val html = """
            <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Farticle">Example Title</a>
            <a class="result__snippet">Today&#x27;s concise &amp; helpful snippet.</a>
        """.trimIndent()
        val results = WebSearchService.parseDuckDuckGoHtml(html)
        assertEquals(1, results.size)
        assertEquals("Example Title", results[0].title)
        assertEquals("https://example.com/article", results[0].url)
        assertEquals("Today's concise & helpful snippet.", results[0].snippet)
    }

    @Test
    fun thoughtParserHandlesImplicitOpeningThinkBlock() {
        val raw = "Thinking Process:\n1. Analyze input\n</think>\n\nHello there!"
        val parsed = ThoughtParser.parse(raw)
        assertEquals("Thinking Process:\n1. Analyze input", parsed.thought)
        assertEquals("Hello there!", parsed.answer)
    }

    @Test
    fun thoughtParserHandlesMultiRoundClosingThinkBlocks() {
        val raw = "Round 1 thought\n</think>\n\nRound 2 thought\n</think>\n\nFinal answer."
        val parsed = ThoughtParser.parse(raw)
        assertTrue(parsed.thought?.contains("Round 1 thought") == true)
        assertTrue(parsed.thought?.contains("Round 2 thought") == true)
        assertFalse(parsed.thought?.contains("</think>") == true)
        assertEquals("Final answer.", parsed.answer)
    }

    @Test
    fun toolRegistryRespectsToolOptions() {
        val settings = AppSettings()
        val defaults = ToolRegistry.activeTools(settings, ToolOptions()).map { it.name }
        assertEquals(listOf("calculate"), defaults)

        val all = ToolRegistry.activeTools(settings, ToolOptions(webSearch = true)).map { it.name }
        assertEquals(listOf("calculate", "web_search", "fetch_webpage"), all)

        val none = ToolRegistry.activeTools(
            settings,
            ToolOptions(webSearch = false, dateTime = false, calculator = false),
        ).map { it.name }
        assertTrue(none.isEmpty())
    }

    @Test
    fun prepareHistoryIncludesDateTimeAndCompactToolResults() {
        val priorAssistant = Message(
            role = Role.Assistant,
            content = "Thinking...\n</think>\n\nIt costs 377.99 RSD.",
            toolCalls = listOf(
                ToolCallRecord(name = "web_search", summary = "Searched \"price\"", arguments = "query: price", result = "Cenoteka: 377.99 RSD"),
            ),
        )
        val messages = listOf(
            Message(role = Role.User, content = "price?"),
            priorAssistant,
            Message(role = Role.User, content = "for 2?"),
        )
        val settings = AppSettings(engine = InferenceEngine.Ollama, systemPrompt = "Be brief.")
        val prepared = ChatViewModel.prepareHistory(messages, settings, ToolOptions(webSearch = true))

        assertEquals(Role.System, prepared.first().role)
        assertTrue(prepared.first().content.contains("Be brief."))
        assertTrue(prepared.first().content.contains("Current local date and time:"))
        assertTrue(prepared.first().content.contains("without calling tools"))

        val assistantWire = prepared[2].content
        assertFalse(assistantWire.contains("Thinking..."))
        assertTrue(assistantWire.contains("Cenoteka: 377.99 RSD"))
        assertTrue(assistantWire.contains("It costs 377.99 RSD."))
    }

    @Test
    fun thoughtParserStripsChannelArtifacts() {
        val raw = "Reasoning\n</think>\n<channel|>Hello there!"
        val parsed = ThoughtParser.parse(raw)
        assertEquals("Reasoning", parsed.thought)
        assertEquals("Hello there!", parsed.answer)
    }

    @Test
    fun chronologicalSegmentsOrderThoughtToolsAndText() {
        var msg = Message(role = Role.Assistant, content = "", timestamp = 1_000L, isStreaming = true)

        msg = msg.appendStreamToken("<th", now = 1_000L)
        msg = msg.appendStreamToken("ink>\nPlan step 1\n</th", now = 3_000L)
        msg = msg.appendStreamToken("ink>\n", now = 4_000L)

        val call = ToolCallRecord(id = "c1", name = "calculate", summary = "Calculated 2+2", arguments = "expression: 2+2")
        msg = msg.recordToolStarted(call, now = 5_000L)
        msg = msg.recordToolFinished(id = "c1", result = "4", isError = false)

        msg = msg.appendStreamToken("Now double-check 4", now = 6_000L)
        msg = msg.appendStreamToken("\n</think>\n<channel|>The answer is 4.", now = 8_000L)
        msg = msg.finishStreaming(now = 9_000L)

        assertEquals(
            listOf(
                MessageSegmentKind.Thought,
                MessageSegmentKind.ToolCall,
                MessageSegmentKind.Thought,
                MessageSegmentKind.Text,
            ),
            msg.segments.map { it.kind },
        )
        assertEquals("Plan step 1", msg.segments[0].text)
        assertEquals(1_000L, msg.segments[0].durationMillis)
        assertEquals("4", msg.segments[1].toolCall?.result)
        assertEquals("Now double-check 4", msg.segments[2].text)
        assertEquals(2_000L, msg.segments[2].durationMillis)
        assertEquals("The answer is 4.", msg.segments[3].text)
        assertEquals("The answer is 4.", msg.answerText)
    }

    @Test
    fun documentAttachmentPromptIncludesDisplayName() {
        val doc = Attachment(type = AttachmentType.Pdf, displayName = "Notes.pdf", extractedText = "Secret PDF content")
        val msg = Message(role = Role.User, content = "Summarize this", attachments = listOf(doc))
        assertEquals("Summarize this", msg.content)
        assertTrue(msg.prompt.contains("[Notes.pdf]"))
        assertTrue(msg.prompt.contains("Secret PDF content"))
    }
}
