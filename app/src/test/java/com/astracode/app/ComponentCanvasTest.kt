package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ComponentCanvasTest {
    @Test fun allThreeFrameworksRoundTripExactEditableRowsAndRejectUnexpectedSource() {
        val items=CanvasKind.entries.mapIndexed { index,kind -> CanvasItem(index+1,kind,"Value "+kind.name) }
        CanvasFramework.entries.forEach { framework ->
            val draft=CanvasDraft(framework,"com.astra.canvas",items)
            val code=generateCanvas(draft)
            assertEquals(draft,parseCanvas(framework,code))
            val edited=code.replace("Value TITLE","Updated heading")
            assertEquals("Updated heading",parseCanvas(framework,edited)?.items?.first()?.label)
            assertNull(parseCanvas(framework,code+"\n// custom behavior"))
            assertNull(parseCanvas(framework,code.replace("Value BUTTON","Value BUTTON\nmalicious")))
            assertNull(parseCanvas(framework,code.replace("Value INPUT","Value INPUT").replace("ASTRA CANVAS ITEMS","UNRECOGNIZED")))
            assertTrue(code.contains("onAction"))
        }
    }
    @Test fun labelStringsCannotEscapeGeneratedSourceAndDuplicateKeysAreRejected() {
        val label="Price "+'$'+"5, \"quoted\", backslash \\, café"
        CanvasFramework.entries.forEach { framework ->
            val draft=CanvasDraft(framework,"com.astra.canvas",listOf(CanvasItem(1,CanvasKind.BUTTON,label)))
            val code=generateCanvas(draft)
            assertTrue(code.contains("\\u0024"))
            assertTrue(code.contains("\\u00e9"))
            assertEquals(label,parseCanvas(framework,code)?.items?.single()?.label)
            assertTrue(runCatching { generateCanvas(draft.copy(items=draft.items+draft.items.first())) }.isFailure)
        }
        assertTrue(runCatching { generateCanvas(CanvasDraft(CanvasFramework.COMPOSE,"com.class.app",listOf(CanvasItem(1,CanvasKind.TEXT,"Hello")))) }.isFailure)
    }
}
