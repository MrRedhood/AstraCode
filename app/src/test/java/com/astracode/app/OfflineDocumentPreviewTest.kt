package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class OfflineDocumentPreviewTest{
    @Test fun markdownEscapesRawHtmlAndJsonIsStrict(){
        val rendered=OfflineDocumentPreview.markdown("# Title\n<script>alert(1)</script>\n- item")
        assertTrue("<h1>Title</h1>" in rendered)
        assertTrue("&lt;script&gt;" in rendered)
        assertFalse("<script>alert" in rendered)
        val rows=OfflineDocumentPreview.json("""{"items":[1,true,"a"]}""")
        assertTrue(rows.any{it.label=="items"&&it.kind=="array"})
        assertTrue(runCatching{OfflineDocumentPreview.json("""{"a":1,"a":2}""")}.isFailure)
    }
    @Test fun svgPreviewIsDataImageAndRejectsExternalActiveContent(){
        val svg="""<svg xmlns="http://www.w3.org/2000/svg" width="20" height="20"><rect width="20" height="20"/></svg>"""
        assertTrue("data:image/svg+xml;base64," in OfflineDocumentPreview.svg(svg))
        assertTrue(runCatching{OfflineDocumentPreview.svg("""<svg><script>alert(1)</script></svg>""")}.isFailure)
        assertTrue(runCatching{OfflineDocumentPreview.svg("""<svg><use href="https://example.invalid/x"/></svg>""")}.isFailure)
        assertTrue(runCatching{OfflineDocumentPreview.svg("""<!DOCTYPE svg SYSTEM "file:///tmp/x"><svg/>""")}.isFailure)
    }
}
