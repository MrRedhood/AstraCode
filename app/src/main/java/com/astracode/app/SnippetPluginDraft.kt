package com.astracode.app

import com.astracode.connectors.AiSecretRedactor
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** A generator can select an editor template only, not contribute executable extension code. */
internal enum class SnippetTemplate(
    val title: String, val prefix: String, val language: String, val tokens: Set<String>, val body: List<String>,
) {
    KotlinFunction("Kotlin function", "kfun", "kotlin", setOf("kotlin", "function"),
        listOf("fun \${1:name}(\${2:value}: \${3:String}): \${4:String} {", "    return \${2:value}", "}", "\$0")),
    KotlinTest("Kotlin test", "ktest", "kotlin", setOf("kotlin", "test", "junit"),
        listOf("@Test fun \${1:example}() {", "    // Arrange, act, and assert", "    \$0", "}")),
    HtmlSection("HTML section", "section", "html", setOf("html", "section"),
        listOf("<section id=\"\${1:section}\">", "  <h2>\${2:Heading}</h2>", "  <p>\$0</p>", "</section>")),
    CssGrid("CSS grid", "grid", "css", setOf("css", "grid"),
        listOf(".\${1:container} {", "  display: grid;", "  gap: \${2:1rem};", "  grid-template-columns: repeat(\${3:2}, 1fr);", "}")),
    MarkdownChecklist("Markdown checklist", "checklist", "markdown", setOf("markdown", "checklist", "readme"),
        listOf("## \${1:Checklist}", "", "- [ ] \${2:First task}", "- [ ] \$0")),
    JsonEntry("JSON entry", "jentry", "json", setOf("json", "object", "entry"),
        listOf("{", "  \"\${1:key}\": \"\${2:value}\"", "}", "\$0")),
}

internal data class SnippetPluginDraft(
    val template: SnippetTemplate, val title: String = template.title, val prefix: String = template.prefix,
) {
    init {
        require(title.length in 1..48 && title.isNotBlank() &&
            title.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) { "Use a short, plain snippet title." }
        require(prefix.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,23}"))) { "Use a prefix beginning with a letter, up to 24 characters." }
        require(!AiSecretRedactor.redact("$title $prefix").wasRedacted) { "Remove credentials from the title or prefix." }
    }

    val filename get() = prefix.lowercase() + ".code-snippets"

    fun artifact(): String = JSONObject().put(title, JSONObject().put("prefix",prefix)
        .put("scope",template.language).put("body",JSONArray(template.body))).toString(2)

    companion object {
        fun fromLocalRequest(request: String): SnippetPluginDraft {
            require(request.length in 1..160) { "Describe an editor snippet in 160 characters or fewer." }
            val words = Regex("[a-z0-9]+").findAll(request.lowercase()).map { it.value }.toSet()
            val ranked = SnippetTemplate.entries.map { it to it.tokens.count { word -> word in words } }.sortedByDescending { it.second }
            val best = ranked.first()
            require(best.second > 0 && ranked.getOrNull(1)?.second != best.second) { "Name one supported template, such as Kotlin test or Markdown checklist." }
            return SnippetPluginDraft(best.first)
        }

        fun fromProposal(input: String): SnippetPluginDraft {
            require(input.length <= 800) { "The snippet proposal is too long." }
            val parser = JSONTokener(input.trim().removePrefix("```json").removeSuffix("```").trim())
            val objectValue = parser.nextValue() as? JSONObject ?: error("Paste one JSON proposal.")
            require(parser.nextClean() == '\u0000' &&
                objectValue.keys().asSequence().toSet() == setOf("template", "title", "prefix")) {
                "Only template, title and prefix are accepted; no commands or executable content."
            }
            return SnippetPluginDraft(SnippetTemplate.valueOf(objectValue.get("template") as? String ?: error("Invalid template.")),
                objectValue.get("title") as? String ?: error("Invalid title."),
                objectValue.get("prefix") as? String ?: error("Invalid prefix."))
        }
    }
}
