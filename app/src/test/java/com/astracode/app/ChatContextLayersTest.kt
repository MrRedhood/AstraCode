package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatContextLayersTest {
    @Test
    fun groupsOnlyIncludedLayersWithoutChangingProviderPromptOrder() {
        val layers = ChatContextLayers(" recent ", " decisions ", "", " older ")
        assertEquals(" recent  decisions  older ", layers.wireText())
        assertEquals(listOf(
            "Recent conversation" to " recent ",
            "Older conversation excerpts" to " older ",
            "Project decisions" to " decisions ",
        ), layers.visibleLayers())
    }

    @Test
    fun showsNoEmptyOrDisabledLayer() {
        assertEquals(emptyList<Pair<String, String>>(), ChatContextLayers("", "  ", "", "").visibleLayers())
    }
}
