package com.localllm.chat.services

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Safe, zero-dependency recursive-descent math expression evaluator. */
object MathEvaluator {
    fun evaluate(expression: String): String {
        // Strip thousand-separator commas (e.g. "1,250 * 2" -> "1250 * 2").
        val normalized = Regex("""(?<=\d),(?=\d{3}\b)""").replace(expression, "")
        val parser = Parser(normalized)
        val value = parser.parseExpression()
        parser.skipWhitespace()
        if (!parser.isAtEnd) {
            error("Invalid expression: unexpected character '${parser.peek()}'")
        }
        if (!value.isFinite()) {
            error("Invalid expression: result is not a finite number")
        }
        return if (round(value) == value && abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            "%.10g".format(value)
        }
    }

    private class Parser(private val input: String) {
        private var index = 0

        val isAtEnd: Boolean get() = index >= input.length
        fun peek(): Char? = input.getOrNull(index)

        fun skipWhitespace() {
            while (peek()?.isWhitespace() == true) index++
        }

        fun parseExpression(): Double {
            var left = parseTerm()
            while (true) {
                skipWhitespace()
                when (peek()) {
                    '+' -> { index++; left += parseTerm() }
                    '-' -> { index++; left -= parseTerm() }
                    else -> break
                }
            }
            return left
        }

        private fun parseTerm(): Double {
            var left = parsePower()
            while (true) {
                skipWhitespace()
                when (peek()) {
                    '*', '×' -> { index++; left *= parsePower() }
                    '/', '÷' -> {
                        index++
                        val right = parsePower()
                        if (right == 0.0) error("Division by zero")
                        left /= right
                    }
                    '%' -> {
                        index++
                        val right = parsePower()
                        if (right == 0.0) error("Division by zero")
                        left %= right
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            skipWhitespace()
            if (peek() == '^') {
                index++
                return base.pow(parsePower())
            }
            return base
        }

        private fun parseUnary(): Double {
            skipWhitespace()
            return when (peek()) {
                '+' -> { index++; parseUnary() }
                '-' -> { index++; -parseUnary() }
                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Double {
            skipWhitespace()
            val ch = peek() ?: error("Invalid expression: unexpected end of input")
            return when {
                ch == '(' -> {
                    index++
                    val value = parseExpression()
                    skipWhitespace()
                    if (peek() != ')') error("Invalid expression: missing closing ')'")
                    index++
                    value
                }
                ch.isDigit() || ch == '.' -> parseNumber()
                ch.isLetter() -> parseIdentifier()
                else -> error("Invalid expression: unexpected '$ch'")
            }
        }

        private fun parseNumber(): Double {
            val start = index
            while (peek()?.let { it.isDigit() || it == '.' } == true) index++
            if (peek() == 'e' || peek() == 'E') {
                index++
                if (peek() == '+' || peek() == '-') index++
                while (peek()?.isDigit() == true) index++
            }
            val slice = input.substring(start, index)
            return slice.toDoubleOrNull() ?: error("Invalid expression: bad number '$slice'")
        }

        private fun parseIdentifier(): Double {
            val start = index
            while (peek()?.isLetterOrDigit() == true) index++
            val name = input.substring(start, index).lowercase()
            skipWhitespace()
            if (peek() == '(') {
                index++
                val arg = parseExpression()
                skipWhitespace()
                if (peek() != ')') error("Invalid expression: missing ')' after $name")
                index++
                return when (name) {
                    "sqrt" -> sqrt(arg)
                    "abs" -> abs(arg)
                    "sin" -> sin(arg)
                    "cos" -> cos(arg)
                    "tan" -> tan(arg)
                    "log", "log10" -> log10(arg)
                    "ln" -> ln(arg)
                    "floor" -> floor(arg)
                    "ceil" -> ceil(arg)
                    "round" -> round(arg)
                    else -> error("Invalid expression: unknown function '$name'")
                }
            }
            return when (name) {
                "pi" -> Math.PI
                "e" -> Math.E
                else -> error("Invalid expression: unknown identifier '$name'")
            }
        }
    }
}
