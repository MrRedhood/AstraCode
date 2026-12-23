package com.astracode.app
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import java.nio.file.Files
import org.junit.Rule
import org.junit.Test
class BufferedLargeFileUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun actualPagedViewerAdvancesWithoutWholeFileText(){
        val root=Files.createTempDirectory("large-file-ui").toFile()
        try{
            java.io.File(root,"large.log").outputStream().use{out->
                repeat(288){out.write(ByteArray(32*1024){i->if(i%80==79)'\n'.code.toByte() else 'x'.code.toByte()})}
            }
            compose.setContent{com.astracode.ui.theme.AstraCodeTheme{BufferedLargeFileDialog(root,"large.log"){}}}
            compose.waitUntil(5000){compose.onAllNodesWithText("Bytes 0–32768",substring=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("large-file-next").performClick()
            compose.waitUntil(5000){compose.onAllNodesWithText("Bytes 32768–65536",substring=true).fetchSemanticsNodes().isNotEmpty()}
        }finally{root.deleteRecursively()}
    }
}
