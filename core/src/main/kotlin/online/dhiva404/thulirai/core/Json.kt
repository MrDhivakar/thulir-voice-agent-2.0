package online.dhiva404.thulirai.core

/** Minimal strict JSON reader/writer so the core has no third-party dependencies. */
object Json {
    fun parse(text: String): Any? {
        val p = Parser(text)
        val value = p.value(0)
        p.ws()
        require(p.i == text.length) { "Trailing data" }
        return value
    }

    fun stringify(v: Any?): String = when (v) {
        null -> "null"
        is String -> quote(v)
        is Boolean, is Int, is Long -> v.toString()
        is Double -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
        is Map<*, *> -> v.entries.joinToString(",", "{", "}") { quote(it.key.toString()) + ":" + stringify(it.value) }
        is Iterable<*> -> v.joinToString(",", "[", "]") { stringify(it) }
        else -> quote(v.toString())
    }

    fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun peek(): Char { require(i < s.length) { "Unexpected end" }; return s[i] }
        private fun expect(c: Char) { require(peek() == c) { "Expected $c at $i" }; i++ }

        fun value(depth: Int): Any? {
            require(depth < 16) { "Too deep" }
            ws()
            return when (peek()) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, i)) { "Bad literal" }
            i += word.length
            return v
        }

        private fun number(): Double {
            val start = i
            while (i < s.length && s[i] in "+-.eE0123456789") i++
            return requireNotNull(s.substring(start, i).toDoubleOrNull()) { "Bad number" }
        }

        private fun str(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = peek(); i++
                if (c == '"') return out.toString()
                if (c != '\\') { out.append(c); continue }
                val e = peek(); i++
                when (e) {
                    'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r')
                    'b' -> out.append('\b'); 'f' -> out.append('\u000C')
                    'u' -> {
                        require(i + 4 <= s.length) { "Bad escape" }
                        out.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                    }
                    '"', '\\', '/' -> out.append(e)
                    else -> throw IllegalArgumentException("Bad escape")
                }
            }
        }

        private fun obj(depth: Int): Map<String, Any?> {
            expect('{'); ws()
            val m = LinkedHashMap<String, Any?>()
            if (peek() == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); expect(':')
                m[k] = value(depth + 1); ws()
                if (peek() == ',') { i++; continue }
                expect('}'); return m
            }
        }

        private fun arr(depth: Int): List<Any?> {
            expect('['); ws()
            val l = ArrayList<Any?>()
            if (peek() == ']') { i++; return l }
            while (true) {
                l.add(value(depth + 1)); ws()
                if (peek() == ',') { i++; continue }
                expect(']'); return l
            }
        }
    }
}
