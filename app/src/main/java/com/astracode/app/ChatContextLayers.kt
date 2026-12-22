package com.astracode.app

internal data class ChatContextLayers(
    val recent: String,
    val decisions: String,
    val architecture: String,
    val archived: String,
) {
    fun wireText(): String = recent + decisions + architecture + archived

    fun visibleLayers(): List<Pair<String, String>> = listOf(
        "Recent conversation" to recent,
        "Older conversation excerpts" to archived,
        "Project decisions" to decisions,
        "Project architecture" to architecture,
    ).filter { (_, body) -> body.isNotBlank() }
}
