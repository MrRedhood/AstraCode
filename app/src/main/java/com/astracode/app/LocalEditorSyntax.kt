package com.astracode.app

import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

internal data class LocalEditorIssue(val line: Int, val column: Int, val message: String)

private class JsonSyntaxError(val offset: Int, val problem: String) : Exception(problem)

/** Strict, bounded JSON syntax validation. Never evaluates the document or resolves references. */
private class LocalJsonSyntax(private val source: String) {
    private var index = 0
    private fun c() = source.getOrNull(index)
    private fun ws() {
        while (true) when (c()) {
            ' ', '\t', '\r', '\n' -> index++
            else -> return
        }
    }
    private fun fail(problem: String): Nothing = throw JsonSyntaxError(index,problem)
    private fun eat(wanted: Char): Boolean = if (c() == wanted) { index++; true } else false
    private fun digit() = c()?.let { it in '0'..'9' } == true
    private fun digits() { if (!digit()) fail("Expected digit"); while (digit()) index++ }
    fun parse() {
        ws(); value(0); ws()
        if (index != source.length) fail("Unexpected text after the JSON value")
    }
    private fun value(depth: Int) {
        if (depth > 96) fail("Nested JSON limit reached")
        ws()
        when (c()) {
            '{' -> objectValue(depth + 1)
            '[' -> array(depth + 1)
            '"' -> string()
            '-' -> number()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            else -> if (digit()) number() else fail("Expected a JSON value")
        }
    }
    private fun literal(word: String) {
        if (!source.startsWith(word,index)) fail("Invalid JSON literal")
        index += word.length
    }
    private fun number() {
        eat('-')
        if (eat('0')) { if (digit()) fail("Leading zeros are not valid JSON") } else digits()
        if (eat('.')) digits()
        if (eat('E') || eat('e')) { if (!eat('+')) eat('-'); digits() }
    }
    private fun string() {
        if (!eat('"')) fail("Expected a quoted string")
        loop@ while (true) {
            when (val next = c()) {
                null -> fail("Unterminated JSON string")
                '"' -> { index++; break@loop }
                '\\' -> {
                    index++
                    when (c()) {
                        '"','\\','/','b','f','n','r','t' -> index++
                        'u' -> {
                            index++
                            repeat(4) {
                                if (c()?.let { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } != true)
                                    fail("Expected four hexadecimal digits after a Unicode escape")
                                index++
                            }
                        }
                        else -> fail("Invalid JSON escape")
                    }
                }
                else -> { if (next.code < 0x20) fail("Unescaped control character in a JSON string"); index++ }
            }
        }
    }
    private fun objectValue(depth: Int) {
        index++; ws()
        if (eat('}')) return
        do {
            ws(); string(); ws()
            if (!eat(':')) fail("Expected colon after a JSON field name")
            value(depth); ws()
            if (eat('}')) return
        } while (eat(','))
        fail("Expected comma or closing brace")
    }
    private fun array(depth: Int) {
        index++; ws()
        if (eat(']')) return
        do {
            value(depth); ws()
            if (eat(']')) return
        } while (eat(','))
        fail("Expected comma or closing bracket")
    }
}

internal fun supportsLocalEditorSyntax(path: String) =
    path.endsWith(".json",true) || path.endsWith(".xml",true)

internal fun localEditorSyntax(path: String, text: String): LocalEditorIssue? {
    if (!supportsLocalEditorSyntax(path) || text.length > 131_072 || text.isEmpty()) return null
    fun issue(offset: Int, message: String): LocalEditorIssue {
        val index = offset.coerceIn(0,text.length)
        val line = 1 + text.take(index).count { it == '\n' }
        return LocalEditorIssue(line,index - text.lastIndexOf('\n',index-1),message)
    }
    if (path.endsWith(".json",true)) {
        return try { LocalJsonSyntax(text).parse(); null }
        catch (failure: JsonSyntaxError) { issue(failure.offset,failure.problem) }
    }
    val doctype = text.indexOf("<!DOCTYPE",ignoreCase = true)
    if (doctype >= 0) return issue(doctype,"Document type declarations are not checked by the local XML parser")
    return try {
        val handler = object : DefaultHandler() {
            private var depth = 0
            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: org.xml.sax.Attributes?) {
                if (++depth > 128) throw SAXException("Nested XML limit reached")
            }
            override fun endElement(uri: String?, localName: String?, qName: String?) { depth-- }
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
            override fun error(e: SAXParseException) { throw e }
            override fun fatalError(e: SAXParseException) { throw e }
        }
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true; isValidating = false }.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.entityResolver = handler
        reader.errorHandler = handler
        reader.parse(InputSource(StringReader(text)))
        null
    } catch (failure: SAXParseException) {
        LocalEditorIssue(failure.lineNumber.coerceAtLeast(1),failure.columnNumber.coerceAtLeast(1),
            cleaned(failure.message ?: "Invalid XML syntax").take(180))
    } catch (_: SAXException) {
        LocalEditorIssue(1,1,"The local XML parser could not validate this document")
    } catch (_: javax.xml.parsers.ParserConfigurationException) {
        LocalEditorIssue(1,1,"Local XML validation is unavailable")
    }
}
