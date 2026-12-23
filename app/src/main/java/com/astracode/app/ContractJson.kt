package com.astracode.app

import java.math.BigDecimal

/**
 * Strict bounded JSON reader for contracts. Android's standard JSONObject parser accepts
 * non-JSON extensions, which would make malformed response fixtures appear valid.
 */
internal class ContractJson(private val raw: String, maxChars: Int = 524288) {
    private var at = 0
    private var nodes = 0
    init { require(maxChars in 1..6*1024*1024 && raw.length <= maxChars) { "JSON exceeds configured character limit." } }
    private fun invalid(): Nothing = throw IllegalArgumentException("Invalid or unsupported JSON at offset $at.")
    private fun space() { while (at < raw.length && raw[at] in " \t\r\n") at++ }
    private fun take(c: Char): Boolean { space(); return if (raw.getOrNull(at) == c) { at++; true } else false }
    private fun need(c: Char) { if (!take(c)) invalid() }
    fun parse(): Any? {
        val value = value(0)
        space()
        if (at != raw.length) invalid()
        return value
    }
    private fun value(depth: Int): Any? {
        if (++nodes > 30_000 || depth > 48) throw IllegalArgumentException("JSON complexity exceeds contract limit.")
        space()
        return when (raw.getOrNull(at)) {
            '{' -> {
                at++
                val map = linkedMapOf<String, Any?>()
                if (!take('}')) {
                    do {
                        space()
                        val key = string()
                        if (map.containsKey(key)) invalid()
                        need(':')
                        map[key] = value(depth + 1)
                    } while (take(','))
                    need('}')
                }
                map
            }
            '[' -> {
                at++
                val list = arrayListOf<Any?>()
                if (!take(']')) {
                    do { list += value(depth + 1) } while (take(','))
                    need(']')
                }
                list
            }
            '"' -> string()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> if (raw.getOrNull(at) == '-' || digit()) number() else invalid()
        }
    }
    private fun literal(text: String, result: Any?): Any? {
        if (!raw.startsWith(text, at)) invalid()
        at += text.length
        return result
    }
    private fun string(): String {
        if (raw.getOrNull(at++) != '"') invalid()
        val result = StringBuilder()
        while (at < raw.length) {
            val ch = raw[at++]
            when {
                ch == '"' -> {
                    val text = result.toString()
                    var i = 0
                    while (i < text.length) {
                        when {
                            Character.isHighSurrogate(text[i]) -> if (++i >= text.length || !Character.isLowSurrogate(text[i])) invalid()
                            Character.isLowSurrogate(text[i]) -> invalid()
                        }
                        i++
                    }
                    return text
                }
                ch == '\\' -> when (val next = raw.getOrNull(at++)) {
                    '"', '\\', '/' -> result.append(next)
                    'b' -> result.append('\b')
                    'f' -> result.append('\u000c')
                    'n' -> result.append('\n')
                    'r' -> result.append('\r')
                    't' -> result.append('\t')
                    'u' -> {
                        if (at + 4 > raw.length) invalid()
                        val digits = raw.substring(at, at + 4)
                        if (digits.any { it !in "0123456789abcdefABCDEF" }) invalid()
                        val code = digits.toInt(16)
                        result.append(code.toChar())
                        at += 4
                    }
                    else -> invalid()
                }
                ch.code < 32 -> invalid()
                else -> result.append(ch)
            }
        }
        invalid()
    }
    private fun digit(): Boolean = raw.getOrNull(at)?.let { it in '0'..'9' } == true
    private fun number(): BigDecimal {
        val start = at
        if (raw.getOrNull(at) == '-') at++
        if (raw.getOrNull(at) == '0') at++
        else {
            if (raw.getOrNull(at)?.let { it in '1'..'9' } != true) invalid()
            while (digit()) at++
        }
        if (raw.getOrNull(at) == '.') {
            at++
            if (!digit()) invalid()
            while (digit()) at++
        }
        if (raw.getOrNull(at) in listOf('e', 'E')) {
            at++
            if (raw.getOrNull(at) in listOf('+', '-')) at++
            if (!digit()) invalid()
            while (digit()) at++
        }
        if (at - start > 256) invalid()
        val parsed = raw.substring(start, at).toBigDecimalOrNull() ?: invalid()
        if (parsed.scale() !in -1000..1000) invalid()
        return parsed
    }
}
