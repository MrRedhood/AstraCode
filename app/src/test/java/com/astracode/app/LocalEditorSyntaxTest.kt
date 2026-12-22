package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class LocalEditorSyntaxTest {
    @Test fun strictJsonRejectsTrailingCommaAndLeadingZerosAtTheirActualLines() {
        assertNull(localEditorSyntax("config.json","{\"rows\":[1,-3e1,true,\"\\u0030\"]}"))
        assertEquals(2,localEditorSyntax("config.json","{\n \"rows\": [1,]\n}")?.line)
        assertEquals("Leading zeros are not valid JSON",localEditorSyntax("config.json","01")?.message)
        assertNotNull(localEditorSyntax("config.json","{unquoted: true}"))
        assertNotNull(localEditorSyntax("config.json","\"bad\\v\""))
    }

    @Test fun xmlIsParsedLocallyWithoutDocumentTypeDeclarations() {
        assertNull(localEditorSyntax("layout.xml","<LinearLayout><TextView/></LinearLayout>"))
        assertEquals(2,localEditorSyntax("layout.xml","<root>\n</other>")?.line)
        assertTrue(localEditorSyntax("layout.xml","<!DOCTYPE root><root/>")!!.message.contains("not checked"))
        assertNull(localEditorSyntax("Main.kt","not parsed here"))
    }
}
