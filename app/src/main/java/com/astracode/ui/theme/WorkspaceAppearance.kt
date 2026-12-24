package com.astracode.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import org.json.JSONObject
import java.io.InputStream

internal enum class Palette(val label: String) { HARBOR("Blueprint"), PLUM("Ember"), INK("Ink") }

internal val LocalAppearance = staticCompositionLocalOf { WorkspaceAppearance() }

/** Portable presentation preferences only. No workspace URIs, account IDs or key material. */
internal data class WorkspaceAppearance(
    val palette: Palette = Palette.HARBOR,
    val fontSize: Int = 14,
    val wrap: Boolean = true,
    val keys: Boolean = true,
    val tools: Boolean = true,
) {
    init { require(fontSize in 8..32) }

    fun encode(): String = JSONObject().apply {
        put("version", 2)
        put("palette", palette.name)
        put("fontSize", fontSize)
        put("wrap", wrap)
        put("keys", keys)
        put("tools", tools)
    }.toString(2)

    fun write(prefs: SharedPreferences, backup: Boolean = false) {
        val change = prefs.edit()
        if (backup) change.putString("previous_appearance", read(prefs).encode())
        change.putString("palette", palette.name)
            .putInt("font_size_sp", fontSize)
            .putBoolean("word_wrap", wrap)
            .putBoolean("editor_keys", keys)
            .putBoolean("floating_tools", tools).apply()
    }

    companion object {
        fun read(prefs: SharedPreferences) = WorkspaceAppearance(
            palette = Palette.entries.find { it.name == prefs.getString("palette", "") } ?: Palette.HARBOR,
            fontSize = prefs.getInt("font_size_sp", 14).coerceIn(8, 32),
            wrap = prefs.getBoolean("word_wrap", true),
            keys = prefs.getBoolean("editor_keys", true),
            tools = prefs.getBoolean("floating_tools", true),
        )

        fun decode(input: InputStream): WorkspaceAppearance {
            val bytes = ByteArray(8193)
            var count = 0
            while (count < bytes.size) {
                val n = input.read(bytes, count, bytes.size - count)
                if (n <= 0) break
                count += n
            }
            require(count in 1..8192)
            val json = JSONObject(bytes.decodeToString(0, count, throwOnInvalidSequence = true))
            val version=json.get("version")
            val fields=setOf("version","palette","fontSize","wrap","keys","tools")
            require(version==1 || version==2)
            require(json.keys().asSequence().toSet()==fields+(if(version==1)setOf("assistant") else emptySet()))
            if(version==1)require(json.get("assistant") is Boolean) // ignored retired appearance flag
            return WorkspaceAppearance(
                Palette.valueOf(json.get("palette") as String),
                json.get("fontSize") as Int,
                json.get("wrap") as Boolean,
                json.get("keys") as Boolean,
                json.get("tools") as Boolean,
            )
        }
    }
}

@Composable
internal fun appearanceStore(): SharedPreferences {
    val context = LocalContext.current
    return remember(context) { context.getSharedPreferences("astracode_editor_preferences", Context.MODE_PRIVATE) }
}

@Composable
internal fun observeAppearance(): WorkspaceAppearance {
    val store = appearanceStore()
    var value by remember(store) { mutableStateOf(WorkspaceAppearance.read(store)) }
    DisposableEffect(store) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
            value = WorkspaceAppearance.read(prefs)
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        value = WorkspaceAppearance.read(store)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}
