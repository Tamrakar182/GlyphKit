package com.glyphkit.glyphscript

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

class ExpressionException(message: String) : Exception(message)

/**
 * A numeric formula such as `0.5 + 0.15 * activeAgents`. It has no loops, assignments or access to
 * anything but the given variables, and its size is limited, so evaluating it always ends quickly.
 */
class Expression private constructor(private val root: Node, val variables: Set<String>) {
    /** Division by zero and other undefined results count as 0. */
    fun evaluate(values: (String) -> Double): Double = root.value(values).let { if (it.isFinite()) it else 0.0 }

    private fun interface Node { fun value(values: (String) -> Double): Double }

    private class Parser(text: String) {
        val variables = mutableSetOf<String>()
        private val tokens = TOKEN.findAll(text).map { it.value }.filter { it.isNotBlank() }.toList()
        private var position = 0

        init {
            if (tokens.joinToString("") != text.filterNot { it.isWhitespace() }) throw ExpressionException("Unexpected character in \"$text\"")
            if (tokens.size > 80) throw ExpressionException("Formula is too long")
        }

        private fun peek() = tokens.getOrNull(position)
        private fun next() = tokens.getOrNull(position++) ?: throw ExpressionException("Formula ends too early")
        private fun expect(token: String) { if (next() != token) throw ExpressionException("Expected \"$token\"") }

        fun parse(): Node = sum(0).also { if (peek() != null) throw ExpressionException("Unexpected \"${peek()}\"") }

        private fun sum(depth: Int): Node {
            if (depth > 12) throw ExpressionException("Formula is nested too deeply")
            var left = product(depth)
            while (peek() == "+" || peek() == "-") {
                val a = left
                val plus = next() == "+"
                val b = product(depth)
                left = Node { if (plus) a.value(it) + b.value(it) else a.value(it) - b.value(it) }
            }
            return left
        }

        private fun product(depth: Int): Node {
            var left = unary(depth)
            while (peek() in setOf("*", "/", "%")) {
                val a = left
                val operator = next()
                val b = unary(depth)
                left = when (operator) {
                    "*" -> Node { a.value(it) * b.value(it) }
                    "/" -> Node { a.value(it) / b.value(it) }
                    else -> Node { a.value(it) % b.value(it) }
                }
            }
            return left
        }

        private fun unary(depth: Int): Node {
            var negative = false
            while (peek() == "-") { next(); negative = !negative }
            val node = atom(depth)
            return if (negative) Node { -node.value(it) } else node
        }

        private fun atom(depth: Int): Node {
            val token = next()
            if (token == "(") return sum(depth + 1).also { expect(")") }
            token.toDoubleOrNull()?.let { number -> return Node { number } }
            if (!token[0].isLetter()) throw ExpressionException("Unexpected \"$token\"")
            if (peek() != "(") {
                variables += token
                return Node { it(token) }
            }
            next()
            val arguments = mutableListOf(sum(depth + 1))
            while (peek() == ",") { next(); arguments += sum(depth + 1) }
            expect(")")
            return function(token, arguments)
        }

        private fun function(name: String, args: List<Node>): Node {
            fun need(count: Int) { if (args.size != count) throw ExpressionException("$name needs $count value${if (count == 1) "" else "s"}") }
            return when (name) {
                "min" -> { need(2); Node { minOf(args[0].value(it), args[1].value(it)) } }
                "max" -> { need(2); Node { maxOf(args[0].value(it), args[1].value(it)) } }
                "clamp" -> { need(3); Node { maxOf(args[1].value(it), minOf(args[2].value(it), args[0].value(it))) } }
                "lerp" -> { need(3); Node { v -> args[0].value(v).let { it + (args[1].value(v) - it) * args[2].value(v) } } }
                "abs" -> { need(1); Node { abs(args[0].value(it)) } }
                "sin" -> { need(1); Node { sin(args[0].value(it)) } }
                "cos" -> { need(1); Node { cos(args[0].value(it)) } }
                "sqrt" -> { need(1); Node { sqrt(args[0].value(it)) } }
                "floor" -> { need(1); Node { floor(args[0].value(it)) } }
                else -> throw ExpressionException("Unknown function \"$name\"")
            }
        }
    }

    companion object {
        private val TOKEN = Regex("""\d+(?:\.\d+)?|\.\d+|[A-Za-z][A-Za-z0-9_]*|[-+*/%(),]""")

        fun parse(text: String): Expression {
            if (text.length > 200) throw ExpressionException("Formula is longer than 200 characters")
            val parser = Parser(text)
            return Expression(parser.parse(), parser.variables)
        }
    }
}
