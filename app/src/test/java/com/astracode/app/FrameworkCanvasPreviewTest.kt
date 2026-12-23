package com.astracode.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class FrameworkCanvasPreviewTest {
    @Test fun staticAssetsRejectTraversalLinksAndAbsolutePaths(){
        val root=kotlin.io.path.createTempDirectory("astra-canvas-preview").toFile()
        val outside=kotlin.io.path.createTempDirectory("astra-outside").toFile()
        try{
            File(root,"index.html").writeText("<html></html>")
            File(outside,"secret.txt").writeText("not preview")
            java.nio.file.Files.createSymbolicLink(File(root,"link.txt").toPath(),File(outside,"secret.txt").toPath())
            assertEquals(File(root,"index.html"),resolveCanvasPreviewFile(root,"/"))
            assertNull(resolveCanvasPreviewFile(root,"/../"+outside.name+"/secret.txt"))
            assertNull(resolveCanvasPreviewFile(root,"/link.txt"))
            assertNull(resolveCanvasPreviewFile(root,"/absent"))
            assertNull(resolveCanvasPreviewFile(root,"//etc/passwd"))
        }finally{eraseCanvasPreview(root);eraseCanvasPreview(outside)}
    }
    @Test fun compileCommandsQuotePathsAndDoNotInstallDependencies(){
        val root=File("/workspace/a'b")
        val temp=File("/cache/preview space")
        val react=canvasHarnessScript(CanvasFramework.REACT,temp,root)
        assertTrue(react.contains(shellQuote(root.absolutePath)));assertTrue(react.contains("node "))
        assertFalse(react.contains("npm install"))
        val flutter=canvasHarnessScript(CanvasFramework.FLUTTER,temp,root)
        assertTrue(flutter.contains("flutter pub get --offline"))
        assertTrue(flutter.contains("--no-web-resources-cdn"))
        assertTrue(flutter.contains(shellQuote(temp.absolutePath)))
    }
    @Test fun accessibilityFindsUnlabeledSmallAndLowContrastControls(){
        assertEquals(21.0,canvasContrast(0,0xffffff),.001)
        assertEquals(1.0,canvasContrast(0xadadad,0xadadad),.001)
        val issues=canvasAccessIssues(listOf(CanvasItem(1,CanvasKind.BUTTON,""),CanvasItem(2,CanvasKind.TEXT,"Label")),mapOf(1 to CanvasAccessMeasure(30f,45f)),2.0,21.0)
        assertEquals(3,issues.size)
        assertTrue(issues.any{it.id==1 && "48 dp" in it.reason})
        assertTrue(issues.any{it.id==2 && "contrast" in it.reason})
    }
}
