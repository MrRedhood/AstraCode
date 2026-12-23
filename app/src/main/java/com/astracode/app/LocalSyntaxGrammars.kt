package com.astracode.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Offline data-only grammar extension. No regexp execution, scripts, network or
 * parser downloads. A grammar chooses one built-in lexer family plus its own keywords.
 * The editor may use a shared lexer family for different language dialects.
 */
internal object LocalSyntaxGrammars {
    private const val MAX_BYTES = 16384
    private const val PREF = "astracode_syntax_grammars"
    @Volatile private var state: List<SyntaxLanguageDefinition> = emptyList()
    private val word = Regex("[A-Za-z_][A-Za-z0-9_]{0,47}")
    private val ext = Regex("[A-Za-z0-9_+-]{1,24}(?:[.][A-Za-z0-9_+-]{1,24}){0,2}")
    private val name = Regex("[A-Za-z0-9][A-Za-z0-9 ._+#-]{0,47}")
    private val allowed = setOf("name", "profile", "extensions", "keywords", "ignoreKeywordCase")
    private val profiles = SyntaxProfile.values().filterNot { it in setOf(SyntaxProfile.PLAIN, SyntaxProfile.HTML, SyntaxProfile.MARKDOWN) }
    fun profileNames(): String = profiles.joinToString(", ") { it.name }

    fun parse(raw: String): List<SyntaxLanguageDefinition> {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Grammar JSON exceeds 16 KiB" }
        val list = ContractJson(raw, MAX_BYTES).parse() as? List<*> ?: error("Expected grammar array")
        require(list.size <= 12) { "At most 12 custom grammars" }
        val extensions = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        return list.map { value ->
            val item = value as? Map<*, *> ?: error("Expected grammar object")
            require(item.keys.all { it in allowed }) { "Unknown grammar field" }
            val label = item["name"] as? String ?: error("Invalid name")
            require(name.matches(label) && names.add(label.lowercase(Locale.ROOT))) { "Invalid or duplicate name" }
            val profileName = item["profile"] as? String ?: error("Invalid profile")
            val profile = profiles.singleOrNull { it.name == profileName } ?: error("Unsupported lexer profile")
            val exts = item["extensions"] as? List<*> ?: error("Expected extensions")
            require(exts.size in 1..12) { "Each grammar needs 1–12 extensions" }
            val suffixes = exts.map { rawSuffix ->
                val suffix = (rawSuffix as? String ?: error("Invalid extension")).lowercase(Locale.ROOT)
                require(ext.matches(suffix) && extensions.add(suffix)) { "Invalid or duplicate extension" }
                suffix
            }
            val keywords = item["keywords"] as? List<*> ?: error("Expected keywords")
            require(keywords.size in 1..150) { "Each grammar needs 1–150 keywords" }
            val ignoreCase = if (item.containsKey("ignoreKeywordCase")) {
                item["ignoreKeywordCase"] as? Boolean ?: error("Invalid ignoreKeywordCase")
            } else false
            val normalized = keywords.map { rawWord ->
                val literal = rawWord as? String ?: error("Invalid keyword")
                require(word.matches(literal)) { "Only literal identifier keywords are supported" }
                if (ignoreCase) literal.lowercase(Locale.ROOT) else literal
            }.toSet()
            SyntaxLanguageDefinition(label, profile, suffixes, customKeywords = normalized,
                ignoreKeywordCase = ignoreCase)
        }
    }

    fun encoded(items: List<SyntaxLanguageDefinition> = state): String {
        val array = JSONArray()
        items.forEach { grammar ->
            array.put(JSONObject().put("name", grammar.name).put("profile", grammar.profile.name)
                .put("extensions", JSONArray(grammar.extensions))
                .put("keywords", JSONArray(grammar.customKeywords.sorted()))
                .put("ignoreKeywordCase", grammar.ignoreKeywordCase))
        }
        return array.toString()
    }
    fun current(): List<SyntaxLanguageDefinition> = state
    fun match(fileName: String): SyntaxLanguageDefinition? = state.asSequence().flatMap { grammar ->
        grammar.extensions.asSequence().map { grammar to it }
    }.filter { (_, suffix) -> fileName.endsWith(".$suffix") || fileName == suffix }
        .maxByOrNull { (_, suffix) -> suffix.length }?.first

    fun load(context: Context) {
        val saved = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("grammars", "[]") ?: "[]"
        state = runCatching { parse(saved) }.getOrElse { emptyList() }
    }

    fun save(context: Context, raw: String): Int {
        val validated = parse(raw)
        val canonical = encoded(validated)
        require(canonical.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Canonical grammar exceeds 16 KiB" }
        check(context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("grammars", canonical).commit()) { "Could not persist grammar settings" }
        state = validated
        return validated.size
    }
    internal fun installForTest(value: List<SyntaxLanguageDefinition>) { state = value }
}
