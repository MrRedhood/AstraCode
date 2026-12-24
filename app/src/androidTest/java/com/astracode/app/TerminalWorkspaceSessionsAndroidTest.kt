package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class TerminalWorkspaceSessionsAndroidTest {
    @Test fun namedSessionSelectionAndWorkspaceClosure(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"terminal-group").toFile()
        val primary=EmbeddedTerminal(context,root)
        try{
            val group=primary.workspaceSessions
            val second=group.create()
            group.rename(second,"Tests")
            assertEquals(second,group.active)
            assertNotSame(primary,group.sessions.last().terminal)
            group.split(1)
            assertEquals(1,group.secondary)
            group.select(1)
            assertEquals(second,group.secondary)
            group.remove(second)
            assertNull(group.secondary)
            assertEquals(1,group.sessions.size)
            group.create()
            primary.closeWorkspace()
            assertEquals(1,group.sessions.size)
        }finally{primary.closeWorkspace();root.deleteRecursively()}
    }
    @Test fun reviewedLaunchLayoutRestoresNamesAndDirectoriesWithoutReplayingProcesses(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"terminal-recovery").toFile()
        java.io.File(root,"src").mkdir()
        val primary=EmbeddedTerminal(context,root)
        try{
            val group=primary.workspaceSessions
            val second=group.create();group.rename(second,"Tests");group.split(1)
            group.saveReviewedLayout(listOf(TerminalSessionDraft(1,"Shell 1","src"),TerminalSessionDraft(second,"Tests","")))
            primary.proStore.saveEnvironment(mapOf("APP_VARIANT" to "debug"))
            primary.proStore.saveBookmarks(listOf(CommandBookmark("List","ls {{arg}}")))
            primary.closeWorkspace()
            val restored=EmbeddedTerminal(context,root)
            try{
                val loaded=restored.workspaceSessions
                assertEquals(listOf("Shell 1","Tests"),loaded.sessions.map{it.label})
                assertEquals(second,loaded.active)
                assertEquals(1,loaded.secondary)
                assertTrue(loaded.sessions.all{it.terminal.session==null})
                assertEquals("src",loaded.sessions.first().terminal.reviewedDirectory().first)
                assertEquals("debug",restored.proStore.environment()["APP_VARIANT"])
                val command="test -n \"\$HOME\" && test -n \"\$PATH\" && test -n \"\$PROJECT\" && printf '%s' \"\$APP_VARIANT\""
                val first=restored.projectCommandRunner().execute(command,timeoutMillis=15000)
                assertTrue(first.succeeded);assertEquals("debug",first.standardOutput)
                restored.proStore.saveEnvironment(mapOf("APP_VARIANT" to "release"))
                val secondRun=restored.projectCommandRunner().execute(command,timeoutMillis=15000)
                assertTrue(secondRun.succeeded);assertEquals("release",secondRun.standardOutput)
                assertEquals("List",restored.proStore.bookmarks().single().name)
                loaded.forgetLayout()
                assertNull(restored.proStore.layout())
            }finally{restored.closeWorkspace()}
        }finally{primary.closeWorkspace();root.deleteRecursively()}
    }
}
