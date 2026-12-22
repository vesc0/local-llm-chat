package com.localllm.chat

import com.localllm.chat.models.AppSettings
import com.localllm.chat.models.Message
import com.localllm.chat.models.Role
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
    }

    @Test
    fun mathEvaluatorDivisionByZeroThrows() {
        assertThrows(IllegalStateException::class.java) {
            MathEvaluator.evaluate("10 / 0")
        }
    }

    @Test
    fun extractReadableTextStripsScriptsAndTags() {
        val html = """
            <html>
              <head><style>body { color: red; }</style><script>alert('x')</script></head>
              <body><h1>Hello &amp; Welcome</h1><p>First <b>paragraph</b>.</p></body>
            </html>
        """.trimIndent()
        val text = WebSearchService.extractReadableText(html)
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("color: red"))
        assertTrue(text.contains("Hello & Welcome"))
        assertTrue(text.contains("First paragraph."))
    }

    @Test
    fun parseDuckDuckGoHtml() {
        val html = """
            <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Farticle">Example Title</a>
            <a class="result__snippet">A concise &amp; helpful snippet.</a>
        """.trimIndent()
        val results = WebSearchService.parseDuckDuckGoHtml(html)
        assertEquals(1, results.size)
        assertEquals("Example Title", results[0].title)
        assertEquals("https://example.com/article", results[0].url)
        assertEquals("A concise & helpful snippet.", results[0].snippet)
    }

    @Test
    fun toolRegistryRespectsToolOptions() {
        val settings = AppSettings()
        val defaults = ToolRegistry.activeTools(settings, ToolOptions()).map { it.name }
        assertEquals(listOf("get_current_datetime", "calculate"), defaults)

        val all = ToolRegistry.activeTools(settings, ToolOptions(webSearch = true)).map { it.name }
        assertEquals(listOf("get_current_datetime", "calculate", "web_search", "fetch_webpage"), all)

        val none = ToolRegistry.activeTools(
            settings,
            ToolOptions(webSearch = false, dateTime = false, calculator = false),
        ).map { it.name }
        assertTrue(none.isEmpty())
    }

    @Test
    fun withSystemPromptCombinesCustomInstructionsAndWebHint() {
        val user = listOf(Message(role = Role.User, content = "Hi"))
        val empty = ChatViewModel.withSystemPrompt(user, AppSettings(), webEnabled = false)
        assertEquals(1, empty.size)

        val settings = AppSettings(systemPrompt = "Be brief.")
        val withBoth = ChatViewModel.withSystemPrompt(user, settings, webEnabled = true)
        assertEquals(2, withBoth.size)
        assertEquals(Role.System, withBoth.first().role)
        assertTrue(withBoth.first().content.contains("Be brief."))
        assertTrue(withBoth.first().content.contains("web_search"))
    }
}
