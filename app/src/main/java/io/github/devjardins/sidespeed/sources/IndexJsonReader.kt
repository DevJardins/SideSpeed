package io.github.devjardins.sidespeed.sources

import java.io.Reader

/** Reads a signed index forward, keeping only the field values requested by the caller. */
internal class IndexJsonReader(private val input: Reader) {
    private var current = input.read()
    private var depth = 0

    fun atObject(): Boolean = peek() == '{'.code
    fun atArray(): Boolean = peek() == '['.code

    fun fields(field: (String?) -> Unit) {
        objectFields(keepNames = true, field)
    }

    fun elements(element: () -> Unit) {
        container('[', ']', element)
    }

    fun string(): String? {
        if (peek() == '"'.code) return readString(keep = true)
        skipValue()
        return null
    }

    fun long(allowQuoted: Boolean = false): Long? {
        val ch = peek()
        return when {
            allowQuoted && ch == '"'.code -> readString(keep = true)?.toLongOrNull()
            ch == '-'.code || ch in '0'.code..'9'.code -> readNumber(keep = true)
            else -> {
                skipValue()
                null
            }
        }
    }

    fun skipValue() {
        when (peek().toChar()) {
            '{' -> objectFields(keepNames = false) { skipValue() }
            '[' -> elements(::skipValue)
            '"' -> readString(keep = false)
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            '-', in '0'..'9' -> readNumber(keep = false)
            else -> throw IllegalArgumentException()
        }
    }

    fun requireEnd() {
        require(peek() == -1) { "Trailing index JSON data" }
    }

    private fun objectFields(keepNames: Boolean, field: (String?) -> Unit) {
        container('{', '}') {
            val name = readString(keepNames)
            expect(':')
            field(name)
        }
    }

    private fun container(open: Char, close: Char, item: () -> Unit) {
        require(depth < MAX_JSON_DEPTH) { "Index JSON nesting limit exceeded" }
        expect(open)
        depth++
        if (!consume(close)) {
            do {
                item()
            } while (consume(','))
            expect(close)
        }
        depth--
    }

    private fun readString(keep: Boolean): String? {
        expect('"')
        var value = if (keep) StringBuilder() else null
        while (true) {
            val ch = advance()
            when {
                ch == '"'.code -> return value?.toString()
                ch < ' '.code -> throw IllegalArgumentException()
                else -> {
                    val decoded = if (ch == '\\'.code) escapedChar() else ch.toChar()
                    if (value?.length == MAX_STRING_CHARS) value = null
                    value?.append(decoded)
                }
            }
        }
    }

    private fun escapedChar(): Char = when (val ch = advance().toChar()) {
        '"', '\\', '/' -> ch
        'b' -> '\b'
        'f' -> '\u000C'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> {
            var code = 0
            repeat(4) {
                val digit = advance().toChar().digitToIntOrNull(16)
                    ?: throw IllegalArgumentException()
                code = code * 16 + digit
            }
            code.toChar()
        }
        else -> throw IllegalArgumentException()
    }

    private fun readNumber(keep: Boolean): Long? {
        val text = if (keep) StringBuilder() else null
        fun take() {
            val ch = advance().toChar()
            // One character beyond the longest Long is enough to detect overflow.
            if (text != null && text.length <= 20) text.append(ch)
        }
        fun digits() {
            require(current in '0'.code..'9'.code) { "Invalid index JSON number" }
            do {
                take()
            } while (current in '0'.code..'9'.code)
        }

        if (current == '-'.code) take()
        if (current == '0'.code) take() else digits()
        var integer = true
        if (current == '.'.code) {
            integer = false
            take()
            digits()
        }
        if (current == 'e'.code || current == 'E'.code) {
            integer = false
            take()
            if (current == '-'.code || current == '+'.code) take()
            digits()
        }
        return if (integer) text?.toString()?.toLongOrNull() else null
    }

    private fun literal(value: String) {
        for (char in value) require(advance() == char.code) { "Invalid index JSON literal" }
    }

    private fun expect(char: Char) {
        require(consume(char)) { "Invalid index JSON structure" }
    }

    private fun consume(char: Char): Boolean {
        if (peek() != char.code) return false
        advance()
        return true
    }

    private fun peek(): Int {
        while (current == ' '.code || current == '\n'.code || current == '\r'.code || current == '\t'.code) advance()
        return current
    }

    private fun advance(): Int {
        val previous = current
        current = input.read()
        return previous
    }

    private companion object {
        const val MAX_STRING_CHARS = 2048
    }
}
