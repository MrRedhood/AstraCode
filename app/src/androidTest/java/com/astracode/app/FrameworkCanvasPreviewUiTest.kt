package com.astracode.app

import android.content.Context
import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.theme.AstraCodeTheme
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FrameworkCanvasPreviewUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualLocalBrowserLoadsScriptAndExecutesInteractiveFixture(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"canvas-render-fixture-").toFile().canonicalFile
        File(root,"index.html").writeText("""<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><button id="go">Go</button><script src="fixture.js"></script>""")
        File(root,"fixture.js").writeText("document.getElementById('go').onclick=()=>document.title='verified action';document.title='loaded fixture';")
        val view=AtomicReference<WebView?>()
        try{
            compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){
                FrameworkCanvasView(FrameworkCanvasBuild(root,root,CanvasFramework.REACT)){view.set(it)}
            }}}
            compose.waitUntil(15000){compose.runOnIdle{view.get()?.title=="loaded fixture"}}
            compose.runOnIdle{requireNotNull(view.get()).evaluateJavascript("document.getElementById('go').click()",null)}
            compose.waitUntil(5000){compose.runOnIdle{view.get()?.title=="verified action"}}
            fun width()=compose.runOnIdle{requireNotNull(view.get()).let{(it.width/it.resources.displayMetrics.density).toInt()}}
            assertTrue(kotlin.math.abs(width()-360)<=2)
            compose.onNodeWithText("Tablet").performScrollTo().performClick()
            compose.waitUntil(5000){kotlin.math.abs(width()-800)<=2}
            compose.runOnIdle{assertFalse(requireNotNull(view.get()).settings.allowFileAccess);assertFalse(requireNotNull(view.get()).settings.allowContentAccess)}
        }finally{eraseCanvasPreview(root)}
    }
}
