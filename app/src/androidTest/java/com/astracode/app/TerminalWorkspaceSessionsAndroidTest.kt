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
}
