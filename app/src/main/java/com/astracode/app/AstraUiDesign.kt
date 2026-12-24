package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal enum class DesignScreen(
    val title: String, val controls: Map<String, String>, val essential: Set<String>,
    val defaultHidden: Set<String> = emptySet(),
    val addedInV3:Set<String> = emptySet(),
) {
    Editor("Editor", linkedMapOf("snippets" to "Snippets", "source" to "Source tools", "find" to "Find or replace",
        "save" to "Save file","project_terminal" to "Project terminal","project_chat" to "Project chat",
        "workspace_tree" to "Workspace tree","project_build" to "Build tools"), setOf("find"),
        setOf("save","project_terminal","project_chat","workspace_tree","project_build"),
        setOf("project_terminal","project_chat","workspace_tree","project_build")),
    Explorer("File explorer", linkedMapOf("new_file" to "New file", "new_folder" to "New folder",
        "open_file" to "Open device file", "saved" to "Saved documents","project_terminal" to "Project terminal",
        "project_chat" to "Project chat","workspace_tree" to "Workspace tree","project_build" to "Build tools"), setOf("new_file"),
        setOf("open_file","saved","project_terminal","project_chat","workspace_tree","project_build"),
        setOf("project_terminal","project_chat","workspace_tree","project_build")),
    Terminal("Terminal", linkedMapOf("quick" to "Quick Run", "tasks" to "Tasks", "logs" to "Logs", "termux" to "Termux",
        "copy_output" to "Copy output","clear_output" to "Clear output","shell_details" to "Shell details"),setOf("quick","termux"),
        setOf("copy_output","clear_output","shell_details"),setOf("copy_output","clear_output","shell_details")),
    Chat("Chat", linkedMapOf("search" to "Search messages", "activity" to "Chat activity", "connection" to "Provider connection",
        "settings" to "AI settings", "browser" to "Browser", "close" to "Close AI chat", "new_chat" to "New chat",
        "project_terminal" to "Project terminal","workspace_tree" to "Workspace tree","project_build" to "Build tools"),
        setOf("settings", "close"), setOf("new_chat","project_terminal","workspace_tree","project_build"),
        setOf("project_terminal","workspace_tree","project_build")),

}

internal enum class DesignPalette { Original, Mint, Lavender, Amber, HighContrast }
internal enum class DesignSpacing(val gap: Int) { Compact(4), Standard(8), Roomy(14) }

internal data class ScreenDesign(
    val screen: DesignScreen,
    val order: List<String> = screen.controls.keys.toList(),
    val labels: Map<String, String> = emptyMap(),
    val zoom: Int = 100,
    val palette: DesignPalette = DesignPalette.Original,
    val spacing: DesignSpacing = DesignSpacing.Standard,
    val hidden: Set<String> = screen.defaultHidden,
) {
    init {
        require(order.size == screen.controls.size && order.toSet() == screen.controls.keys) { "Keep every supported control exactly once" }
        require(labels.all { (id, text) -> id in screen.controls && text.length in 1..24 && text.isNotBlank() &&
            text.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } }) { "Use short, plain control labels" }
        require(hidden.all { it in screen.controls && it !in screen.essential }) { "Essential controls must stay visible" }
        require(zoom in 80..125) { "Text zoom must be 80–125%" }
    }

    val visibleOrder get() = order.filterNot { it in hidden }

    fun visible(id: String, on: Boolean) = copy(hidden = if (on) hidden - id else hidden + id)

    fun label(id: String) = labels[id] ?: screen.controls.getValue(id)
    fun move(id: String, offset: Int): ScreenDesign {
        val from = order.indexOf(id)
        if (from < 0 || offset == 0) return this
        val to = (from + offset.coerceIn(-order.size, order.size)).coerceIn(order.indices)
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun relabel(id: String, text: String): ScreenDesign = copy(labels = if (text.isBlank()) labels - id
        else labels + (id to text))

    fun encode(): String = JSONObject()
        .put("version", 3).put("screen", screen.name).put("zoom", zoom)
        .put("spacing", spacing.name).put("palette", palette.name)
        .put("order", JSONArray(order)).put("labels", JSONObject(labels)).put("hidden", JSONArray(hidden.toList())).toString()

    companion object {
        fun decode(raw: String, expected: DesignScreen): ScreenDesign {
            require(raw.length <= 2_400) { "The design proposal is too long" }
            val s = raw.trim().removePrefix("```json").removeSuffix("```").trim()
            require(ContractJson(s,maxChars=2400).parse() is Map<*,*>){"Paste a strict design JSON object."}
            val tokener = JSONTokener(s)
            val data = tokener.nextValue() as? JSONObject ?: error("Paste one JSON object")
            require(tokener.nextClean() == '\u0000') { "Paste only the design JSON object" }
            require(data.keys().asSequence().toSet() == setOf("version", "screen", "zoom", "spacing", "palette", "order", "labels", "hidden")) {
                "Unexpected design fields"
            }
            val version = data.get("version") as? Int ?: error("Invalid design format")
            require(version in 1..3 && data.get("screen") == expected.name) { "Proposal belongs to a different screen or format" }
            val legacyHidden=expected.defaultHidden-expected.addedInV3
            val expectedIds=when(version){1->expected.controls.keys-expected.addedInV3-legacyHidden;2->expected.controls.keys-expected.addedInV3;else->expected.controls.keys}
            val migratedIds=when(version){1->legacyHidden+expected.addedInV3;2->expected.addedInV3;else->emptySet()}
            val rawOrder = data.getJSONArray("order")
            require(rawOrder.length() == expectedIds.size)
            val original = List(rawOrder.length()) { rawOrder.get(it) as? String ?: error("Invalid control ID") }
            require(original.toSet() == expectedIds) { "Keep every supported control exactly once" }
            val order = original + migratedIds
            val rawLabels = data.getJSONObject("labels")
            val labels = rawLabels.keys().asSequence().associateWith { rawLabels.get(it) as? String ?: error("Invalid label") }
            val hidden = data.getJSONArray("hidden")
            require(hidden.length() <= expected.controls.size)
            val hiddenIds = List(hidden.length()) { hidden.get(it) as? String ?: error("Invalid control ID") }.toSet() +
                migratedIds
            return ScreenDesign(expected, order, labels, data.get("zoom") as? Int ?: error("Zoom must be an integer"),
                DesignPalette.valueOf(data.getString("palette")), DesignSpacing.valueOf(data.getString("spacing")), hiddenIds)
        }
    }
}

internal class AstraDesignStore(private val preferences: SharedPreferences, private val workspace: String) {
    private val active = mutableStateMapOf<DesignScreen, ScreenDesign>()
    private val previous = mutableStateMapOf<DesignScreen, ScreenDesign>()
    private fun key(screen: DesignScreen) = "astra-design:${workspace}:${screen.name}"
    init {
        DesignScreen.entries.forEach { screen ->
            active[screen] = read(key(screen), screen) ?: ScreenDesign(screen)
            read(key(screen) + ":undo", screen)?.let { previous[screen] = it }
        }
    }

    private fun read(key: String, screen: DesignScreen) = preferences.getString(key,null)?.let {
        runCatching { ScreenDesign.decode(it, screen) }.getOrNull()
    }

    operator fun get(screen: DesignScreen): ScreenDesign = active.getValue(screen)
    fun canUndo(screen: DesignScreen): Boolean = screen in previous

    // Separate from the live layout and undo history. Only validated preview state is stored.
    fun draft(screen: DesignScreen): ScreenDesign? =
        read(key(screen) + ":draft", screen)?.takeIf { it != get(screen) }

    fun saveDraft(design: ScreenDesign) {
        val editor = preferences.edit()
        if (design == get(design.screen)) editor.remove(key(design.screen) + ":draft")
        else editor.putString(key(design.screen) + ":draft", design.encode())
        editor.apply()
    }

    fun discardDraft(screen: DesignScreen) {
        preferences.edit().remove(key(screen) + ":draft").apply()
    }

    fun apply(design: ScreenDesign) {
        val screen = design.screen
        val before = get(screen)
        if (before == design) { discardDraft(screen); return }
        preferences.edit().putString(key(screen), design.encode())
            .putString(key(screen) + ":undo", before.encode()).remove(key(screen) + ":draft").apply()
        previous[screen] = before
        active[screen] = design
    }

    fun undo(screen: DesignScreen): Boolean {
        val back = previous[screen] ?: return false
        preferences.edit().putString(key(screen), back.encode()).remove(key(screen) + ":undo").remove(key(screen) + ":draft").apply()
        active[screen] = back
        previous.remove(screen)
        return true
    }
}

internal fun designerFontScale(androidFontScale: Float, zoom: Int): Float {
    val relative = zoom.coerceIn(80,125) / 100f
    return androidFontScale * if (androidFontScale > 1f) relative.coerceAtLeast(1f) else relative
}

@Composable
internal fun AstraScreenDesign(spec: ScreenDesign, content: @Composable () -> Unit) {
    val existing = LocalDensity.current
    val palette = MaterialTheme.colorScheme
    val tint = when (spec.palette) {
        DesignPalette.Original, DesignPalette.HighContrast -> null
        DesignPalette.Mint -> if (palette.surface.red < .5f) Color(0xFFA0EED2) else Color(0xFF006B55)
        DesignPalette.Lavender -> if (palette.surface.red < .5f) Color(0xFFD9C6FF) else Color(0xFF5D4092)
        DesignPalette.Amber -> if (palette.surface.red < .5f) Color(0xFFFFD88B) else Color(0xFF714C00)
    }
    val colors = when {
        spec.palette == DesignPalette.HighContrast -> darkColorScheme(
            primary = Color(0xFFFFFF75), onPrimary = Color.Black, background = Color.Black, onBackground = Color.White,
            surface = Color(0xFF101014), onSurface = Color.White, surfaceVariant = Color(0xFF2A2930),
            onSurfaceVariant = Color(0xFFF1F1F1), outline = Color.White, outlineVariant=Color(0xFFBFC4C4),
            surfaceContainerLowest=Color.Black,surfaceContainerLow=Color(0xFF111616),surfaceContainer=Color(0xFF1B2121),
            surfaceContainerHigh=Color(0xFF242A2A),surfaceContainerHighest=Color(0xFF333939),
            secondary=Color(0xFFA3F6D1),onSecondary=Color.Black,
        )
        tint != null -> palette.copy(primary = tint,
            onPrimary = if (palette.surface.red < .5f) Color(0xFF141119) else Color.White)
        else -> palette
    }
    // Keep a stable composition path so palette changes retain screen state and focus.
    CompositionLocalProvider(LocalDensity provides Density(existing.density, designerFontScale(existing.fontScale, spec.zoom))) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

internal const val DESIGN_HELP = "Offline: try ‘make text bigger’, ‘compact layout’, ‘dark high contrast’, ‘move Find or replace before Snippets’, ‘add Project terminal to editor’, or ‘hide Snippets’. Only supported native shortcuts can be shown or hidden."

internal fun localDesignRequest(base: ScreenDesign, raw: String): ScreenDesign {
    require(raw.length in 1..160) { DESIGN_HELP }
    val request = raw.trim().lowercase().replace(Regex("\\s+"), " ").trimEnd('.', '!', '?')
    val named = listOf(
        DesignScreen.Editor to "editor", DesignScreen.Explorer to "file explorer",
        DesignScreen.Terminal to "terminal", DesignScreen.Chat to "chat",
    ).filter { (_, word) -> Regex("\\b" + word + "\\b").containsMatchIn(request) }
    fun resolve(input: String): String {
            val rawKey = input.trim().trim('"', '\'')
            val key=when(rawKey){"terminal"->"project terminal";"chat"->"project chat";"project tree"->"workspace tree";"build"->"build tools";else->rawKey}
            return base.screen.controls.keys.singleOrNull { id ->
                id.lowercase() == key || base.label(id).lowercase() == key ||
                    base.screen.controls.getValue(id).lowercase() == key
            } ?: error("Use the name of a reorderable control on this screen.")
    }
    val visibility = Regex("""(add|show|hide|remove) (.+)""").matchEntire(request)
    if (visibility != null) {
        val (action, control) = visibility.destructured
        val destination=base.screen.title.lowercase()
        val local=control.removeSuffix(" to "+destination).removeSuffix(" in "+destination).removeSuffix(" from "+destination).removeSuffix(" on "+destination)
        val id = resolve(local.removePrefix("the ").removeSuffix(" button").removeSuffix(" shortcut"))
        return base.visible(id, action == "add" || action == "show")
    }
    val move = Regex("""move (.+?) (before|after) (.+)""").matchEntire(request)
    if (move != null) {
        val from = resolve(move.groupValues[1])
        val target = resolve(move.groupValues[3])
        require(from != target) { "Choose two different controls." }
        val order = base.order.filterNot { it == from }.toMutableList()
        val targetIndex = order.indexOf(target)
        order.add(targetIndex + if (move.groupValues[2] == "after") 1 else 0, from)
        return base.copy(order = order)
    }
    require(named.all { it.first == base.screen }) { "Select the requested screen first." }
    val words = request.split(' ').toSet()
    val larger = words.any { it in setOf("bigger", "larger", "increase") } || "zoom in" in request
    val smaller = words.any { it in setOf("smaller", "decrease") } || "zoom out" in request
    val compact = "compact" in words
    val roomy = words.any { it in setOf("roomy", "spacious") }
    val highContrast = "high contrast" in request || "dark" in words
    val font = Regex("""(?:zoom|text|font) (?:to )?(\d{2,3})%""").find(request)?.groupValues?.get(1)?.toInt()
    val safeWords = setOf("make", "the", "my", "a", "more", "text", "font", "screen", "appearance", "layout",
        "editor", "chat", "terminal", "file", "explorer", "ui", "please", "to", "use", "set", "and",
        "larger", "bigger", "increase", "smaller", "decrease", "zoom", "in", "out", "compact", "roomy", "spacious",
        "dark", "high", "contrast", "mode")
    require(words.all { it in safeWords || it.matches(Regex("""\d{2,3}%""")) } &&
        !(larger && smaller) && !(compact && roomy) && !(font != null && (larger || smaller)) &&
        (larger || smaller || compact || roomy || highContrast || font != null)) { DESIGN_HELP }
    if (font != null) require(font in 80..125) { "Text zoom must be 80–125%." }
    return base.copy(
        zoom = font ?: when { larger -> (base.zoom + 10).coerceAtMost(125); smaller -> (base.zoom - 10).coerceAtLeast(80); else -> base.zoom },
        spacing = when { compact -> DesignSpacing.Compact; roomy -> DesignSpacing.Roomy; else -> base.spacing },
        palette = if (highContrast) DesignPalette.HighContrast else base.palette,
    )
}
