package com.astracode.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun Bench.customSyntaxGrammarPanel() {
    val context = LocalContext.current.applicationContext
    var raw by remember { mutableStateOf(LocalSyntaxGrammars.encoded()) }
    var message by remember { mutableStateOf("") }
    SectionHeading("Offline syntax grammars")
    Note("Built-in language associations share lightweight lexer profiles. Add your own literal keyword list and extensions here. Custom associations take priority over built-in extension matches; special named files keep their built-in profile. Unknown formats remain plain text. No executable grammars, model calls, or internet.")
    Note("Available lexer profiles: " + LocalSyntaxGrammars.profileNames())
    OutlinedTextField(raw, { raw = it.take(16384) }, enabled = idle, modifier = Modifier.fillMaxWidth(),
        label = { Text("Grammar JSON") }, minLines = 4, maxLines = 8)
    button("Load example grammar") {
        raw = """[{"name":"Example DSL","profile":"C_LIKE","extensions":["example","ex.dsl"],"keywords":["entity","field","rule"],"ignoreKeywordCase":false}]"""
        message = "Example only; not saved."
    }
    button("Validate and save local grammars") {
        message = runCatching { "Saved ${LocalSyntaxGrammars.save(context, raw)} custom grammars. Reopen any existing editor to reload highlighting." }
            .getOrElse { it.message ?: "Invalid grammar" }
    }
    button("Reset custom grammars") {
        message = runCatching {
            LocalSyntaxGrammars.save(context, "[]"); raw = "[]"; "Built-in syntax associations restored."
        }.getOrElse { it.message ?: "Could not reset grammar settings" }
    }
    if (message.isNotBlank()) Note(message)
}
