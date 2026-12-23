package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class AdvancedFolderAndLayoutTest {
    @Test fun nestedPythonIndentationFoldsWithoutEditingText(){
        val source="def f():\n    if ready:\n        run()\n    return 1\n\nclass G:\n    pass"
        val regions=findAdvancedFoldRegions("a.py",source)
        assertEquals(listOf(1,2,6),regions.map{it.startLine})
        assertEquals(listOf(4,3,7),regions.map{it.endLine})
        val transformed=codeFoldingVisualTransformation(regions,setOf(2),showLineNumbers=false)
            .filter(androidx.compose.ui.text.AnnotatedString(source))
        assertTrue("lines folded" in transformed.text.text)
        assertFalse("run()" in transformed.text.text)
        assertTrue("return 1" in transformed.text.text)
        assertTrue(findAdvancedFoldRegions("a.py","def f():\n    \"\"\"doc\"\"\"\n    pass").isEmpty())
    }
    @Test fun layoutBounds(){assertTrue(runCatching{EditorWorkspaceLayout(treePercent=100)}.isFailure)}
}
