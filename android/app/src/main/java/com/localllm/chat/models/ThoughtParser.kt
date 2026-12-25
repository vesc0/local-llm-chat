package com.localllm.chat.models

object ThoughtParser {
    data class Result(val thought: String?, val answer: String)

    val openers = listOf("<think", "<thought", "<|begin_of_thought|>")
    val closers = listOf("</think>", "</thought>", "<|end_of_thought|>")

    private val regex = Regex(
        """<(?:think|thought|\|begin_of_thought\|)>([\s\S]*?)(?:</(?:think|thought)>|<\|end_of_thought\|>|\z)""",
        RegexOption.IGNORE_CASE,
    )

    private val openRegex = Regex(
        """<(?:think|thought|\|begin_of_thought\|)>""",
        RegexOption.IGNORE_CASE,
    )

    private val closingRegex = Regex(
        """</(?:think|thought)>|<\|end_of_thought\|>""",
        RegexOption.IGNORE_CASE,
    )

    private val artifactRegex = Regex(
        """<channel\|>|<\|channel>(?:thought\s*)?""",
        RegexOption.IGNORE_CASE,
    )

    fun stripArtifacts(text: String): String =
        if (text.isEmpty()) text else artifactRegex.replace(text, "")

    fun firstOpenTag(text: String): MatchResult? =
        if (text.isEmpty()) null else openRegex.find(text)

    fun firstCloseTag(text: String): MatchResult? =
        if (text.isEmpty()) null else closingRegex.find(text)

    /**
     * Splits a reply into its reasoning trace and its answer.
     * Also handles chat templates that inject `<think>` in the prompt so the model's
     * output begins mid-thought and emits only the closing `</think>`.
     */
    fun parse(content: String): Result {
        val matches = regex.findAll(content).toList()
        if (matches.isNotEmpty()) {
            val thought = matches
                .map { stripArtifacts(it.groupValues[1]).trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
            return Result(thought.ifEmpty { null }, stripArtifacts(regex.replace(content, "")).trim())
        }
        val lastClose = closingRegex.findAll(content).lastOrNull()
        if (lastClose != null) {
            val rawThought = content.substring(0, lastClose.range.first)
            val cleanedThought = stripArtifacts(closingRegex.replace(rawThought, "\n\n")).trim()
            val answer = stripArtifacts(content.substring(lastClose.range.last + 1)).trim()
            return Result(cleanedThought.ifEmpty { null }, answer)
        }
        return Result(null, stripArtifacts(content))
    }
}

/** Wraps reasoning delivered separately from the answer in the `<think>` tags the UI parses. */
class ThoughtTagger {
    private var isThinking = false

    fun render(thought: String?, content: String?) = buildString {
        if (!thought.isNullOrEmpty()) {
            if (!isThinking) append("<think>\n").also { isThinking = true }
            append(thought)
        }
        if (!content.isNullOrEmpty()) {
            if (isThinking) append("\n</think>\n").also { isThinking = false }
            append(content)
        }
    }

    /** Closes a thought left open when the stream ends mid-reasoning. */
    fun finish() = if (isThinking) "\n</think>\n".also { isThinking = false } else ""
}
