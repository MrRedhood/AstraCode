package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AdvancedEditorXTest {
    @Test fun exactHexPatchAndBinaryComparison(){
        val original=byteArrayOf(0x00,0x41,0x7f,0x20)
        val rows=EditorX.hexRows(original,0)
        assertEquals("00 41 7F 20",EditorX.hex(rows.single().bytes))
        assertEquals("·A· ",rows.single().ascii)
        val changed=EditorX.patch(original,1,EditorX.parseHex("FF 01"))
        assertArrayEquals(byteArrayOf(0,0xff.toByte(),1,0x20),changed)
        assertArrayEquals(byteArrayOf(0,0x41,0x7f,0x20),original)
        assertEquals(2,EditorX.compare(original,changed).count)
        assertEquals(3,EditorX.compare(original,byteArrayOf(0,0xff.toByte())).count)
        assertThrows(IllegalArgumentException::class.java){EditorX.patch(original,3,byteArrayOf(1,2))}
        assertThrows(IllegalArgumentException::class.java){EditorX.parseHex("a")}
        assertTrue(runCatching{EditorX.bytePath("../secret.bin")}.isFailure)
        assertTrue(runCatching{EditorX.bytePath("release.jks")}.isFailure)
        assertEquals("assets/demo.bin",EditorX.bytePath("assets/demo.bin"))
    }
    @Test fun strictCharacterConversionAndUnicodeInspector(){
        val original=byteArrayOf('c'.code.toByte(),'a'.code.toByte(),'f'.code.toByte(),0xe9.toByte())
        val utf8=EditorX.convert(original,"ISO-8859-1","UTF-8")
        assertEquals("café",utf8.toString(Charsets.UTF_8))
        assertTrue(runCatching{EditorX.convert(utf8,"UTF-8","UTF-16BE")}.isSuccess)
        assertTrue(runCatching{EditorX.convert(byteArrayOf(0xc3.toByte()),"UTF-8","UTF-16LE")}.isFailure)
        assertTrue(runCatching{EditorX.encode("🐈","ISO-8859-1")}.isFailure)
        val unicode=EditorX.unicodeIssues("x\u202e\u00a0é🐈")
        assertEquals("Bidirectional control",unicode[0].kind)
        assertEquals("Non-standard space",unicode[1].kind)
        assertEquals(0x1f408,unicode.last().codePoint)
    }
    @Test fun regexAndConfigUseRealBoundedAnalysis(){
        val hits=EditorX.regexHits("[0-9]+","x:12 y:98",false)
        assertEquals(listOf("12","98"),hits.map{it.match})
        assertEquals(2,hits.first().start)
        assertThrows(IllegalArgumentException::class.java){EditorX.regexHits("(a+)+","a".repeat(500),false)}
        val yaml=EditorX.configValidate("YAML","app:\n  name: demo\n  version: 1\n")
        assertTrue(yaml.supported)
        assertTrue(yaml.findings.isEmpty())
        assertTrue(EditorX.configValidate("YAML","app:\n  name: demo\n  name: next").findings.any{it.contains("duplicate",ignoreCase=true)})
        val yamlList=EditorX.configValidate("YAML","list:\n  - value\n  - second\n---\n{other: true}")
        assertTrue(yamlList.supported&&yamlList.findings.isEmpty())
        assertFalse(EditorX.configValidate("YAML","root: &alias [one]\ncopy: *alias").supported)
        assertFalse(EditorX.configValidate("YAML","bad: !!java.lang.Runtime {}").supported)
        assertFalse(EditorX.configValidate("YAML","nested: "+"[".repeat(45)+"1"+"]".repeat(45)).supported)
        assertTrue(EditorX.configValidate("YAML","bad: [one").findings.isNotEmpty())
        val toml=EditorX.configValidate("TOML","[app]\nversion = 1\nactive = true\nname = \"Demo\"")
        assertTrue(toml.supported)
        assertTrue(toml.findings.isEmpty())
        val tomlArray=EditorX.configValidate("TOML","items = [1,2]\n[fixture]\nvalue = {alpha=1, beta = true}")
        assertTrue(tomlArray.supported&&tomlArray.findings.isEmpty())
        assertTrue(EditorX.configValidate("TOML","key = 1\nkey = 2").findings.isNotEmpty())
        assertFalse(EditorX.configValidate("TOML","nested = "+"[".repeat(45)+"1"+"]".repeat(45)).supported)
        assertTrue(EditorX.configValidate("TOML","broken = [1,").findings.isNotEmpty())
    }
    @Test fun typedJsonTreeChangesRetainNestedStructure(){
        val source="""{"a":{"items":[1,2],"keep":true},"name":"demo"}"""
        val rows=EditorX.jsonRows(source)
        assertTrue(rows.any{it.path==listOf("a","items","1")&&it.kind=="number"})
        val changed=EditorX.jsonEdit(source,listOf("a","items","1"),"Replace","","\"two\"")
        assertTrue(EditorX.jsonRows(changed).any{it.path==listOf("a","items","1")&&it.kind=="string"&&it.display=="two"})
        val added=EditorX.jsonEdit(changed,listOf("a"),"Add field","new","123.45")
        assertTrue(EditorX.jsonRows(added).any{it.label=="new"&&it.kind=="number"})
        val removed=EditorX.jsonEdit(added,listOf("name"),"Remove","","")
        assertFalse(EditorX.jsonRows(removed).any{it.label=="name"})
        assertTrue(EditorX.jsonRows(removed).any{it.label=="keep"&&it.display=="true"})
        assertThrows(IllegalArgumentException::class.java){EditorX.jsonEdit(source,listOf("a"),"Add field","keep","false")}
        assertThrows(IllegalArgumentException::class.java){EditorX.jsonRows("""{"x":1,"x":2}""")}
    }
    @Test fun recognizedDeclarationChangesAndNonoverlappingMerge(){
        val diff=EditorX.structuralDiff("Demo.kt","fun value(){ return 1 }\n","fun value(){ return 2 }\nfun other(){ return 3 }\n")
        assertTrue(diff.any{it.label.contains("value")&&it.state=="Changed"})
        assertTrue(diff.any{it.label.contains("other")&&it.state=="Added"})
        assertEquals("A\nb\nC",OfflineThreeWay.merge("a\nb\nc","A\nb\nc","a\nb\nC"))
        assertNull(OfflineThreeWay.merge("a\nb","x\nb","y\nb"))
    }
    @Test fun previewProfileAndScopedWebResourceValidation(){
        val profile=PreviewProfile("web/index.html","tablet",true,"hi","Web")
        assertEquals(profile,PreviewProfile.decode(profile.encode()))
        assertTrue(previewResourceAllowed("web/index.html","web/styles.css"))
        assertFalse(previewResourceAllowed("web/index.html","private/styles.css"))
        assertTrue(runCatching{advancedPreviewPath("web/.git/config.js")}.isFailure)
        assertTrue(runCatching{advancedPreviewPath("../page.html")}.isFailure)
        assertTrue(allowedPreviewExpression("window.innerWidth"))
        assertTrue(allowedPreviewExpression("2*(4+8)"))
        assertFalse(allowedPreviewExpression("fetch('https://outside.example')"))
        val page=themedPreviewDocument("<html><body><h2>Local</h2></body></html>",true)
        assertTrue(page.contains("color-scheme:dark"))
        assertTrue(page.contains("RTCPeerConnection"))
        validatePreviewVectorPath("M0 0 L24 24 Z",24f,24f)
        assertTrue(runCatching{validatePreviewVectorPath("M1e30 0",24f,24f)}.isFailure)
        assertTrue(runCatching{validatePreviewVectorPath("M0 0",.00001f,24f)}.isFailure)
        assertTrue(page.contains("name=\"viewport\""))
        assertEquals("app/src/main/res/values/strings.xml" to "app/src/main/res/values-hi-rIN/strings.xml",
            previewStringPaths("app/src/main/res/layout/main.xml","hi-IN"))
        assertEquals("नमस्ते",localizedPreviewLabel("@string/title",mapOf("title" to "नमस्ते")))
    }

    @Test fun previewFormStateOnlySafeReviewedControlKinds(){
        val state=PreviewFormState("index.html","a".repeat(64),listOf(
            PreviewFormControl("fixture-toggle","checkbox","true"),
            PreviewFormControl("fixture-options","select","2"),
            PreviewFormControl("fixture-range","range","12.5")
        ))
        assertEquals(state,PreviewFormState.decode(state.encode()))
        assertTrue(previewFormRestoreScript(state).contains("fixture-toggle"))
        assertTrue(runCatching{PreviewFormControl("api-token","checkbox","true")}.isFailure)
        assertTrue(runCatching{PreviewFormControl("fixture-text","text","secret")}.isFailure)
        assertTrue(runCatching{PreviewFormControl("fixture-select","select","12345")}.isFailure)
        assertTrue(runCatching{PreviewFormState("index.html","bad",state.controls)}.isFailure)
        assertTrue(runCatching{PreviewFormState("index.html","a".repeat(64),state.controls+state.controls.first())}.isFailure)
    }

    @Test fun lostRendererIsReleasedOnceWithoutReusingOrStoppingIt(){
        var stops=0;var destroys=0
        val lost=PreviewRenderLifecycle()
        lost.markLost()
        lost.close({stops++},{destroys++})
        lost.close({stops++},{destroys++})
        assertEquals(0,stops);assertEquals(1,destroys)
        val normal=PreviewRenderLifecycle()
        normal.close({stops++},{destroys++})
        normal.close({stops++},{destroys++})
        assertEquals(1,stops);assertEquals(2,destroys)
    }
}
