package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ChatProjectAccessTest {
    @Test fun listAliasesNeverEscapeTheProjectRoot() {
        for(alias in listOf("",".","/","./")) assertEquals("",chatListPath(alias))
        assertEquals("src",chatListPath("src/"))
        assertEquals("src/nested",chatListPath("src/nested/"))
        for(invalid in listOf("..","../","../outside","src/../","/data","/data/","//","src//","src/./","a\\b",".astracode/private",".ASTRACODE/private",".git",".gradle",".astracode-operations/items")) {
            assertTrue("Should reject $invalid",runCatching{chatListPath(invalid)}.isFailure)
        }
    }

    @Test fun listReportsConnectedEmptyRootAndReturnedFoldersAreUsable() {
        val root=Files.createTempDirectory("chat-project")
        val storage=FileManagementSystem(root)
        try {
            assertTrue(listChatProjectFiles(storage,".").contains("connected project folder is empty"))
            storage.createDirectory(".git")
            storage.writeText(".git/hidden.txt","not a project source")
            storage.createDirectory("src")
            storage.writeText("src/Main.kt","val sample = 1")
            assertEquals("src/",listChatProjectFiles(storage,"/"))
            assertEquals("src/Main.kt",listChatProjectFiles(storage,"src/"))
        } finally { storage.close(); root.toFile().deleteRecursively() }
    }

    @Test fun onlyConnectedProjectToolsAdvertiseProjectAccess() {
        val enabled=setOf(ChatTool.LIST,ChatTool.READ,ChatTool.CREATE)
        assertFalse(toolGuide(enabled).contains("connected the user's active project"))
        val connected=toolGuide(enabled,projectConnected=true)
        assertTrue(connected.contains("connected the user's active project"))
        assertTrue(connected.contains("""ASTRA_TOOL {"name":"LIST","input":""}"""))
        assertTrue(connected.contains("asks for approval when required"))
        assertFalse(toolGuide(setOf(ChatTool.WEB),projectConnected=true).contains("connected the user's active project"))
    }
}
