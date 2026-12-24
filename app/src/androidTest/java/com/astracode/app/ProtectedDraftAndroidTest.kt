package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProtectedDraftAndroidTest{
    @Test fun durableProtectedPreviewSurvivesPageAndWorkspaceAndRejectsStaleOverwrite()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="protected-preview-"+UUID.randomUUID()
        val otherId="protected-preview-other-"+UUID.randomUUID()
        val records=ProjectRecords(context,id)
        val other=ProjectRecords(context,otherId)
        try{
            val vault=ProtectedTextWorkspace(records)
            vault.create(mapOf("src/Main.kt" to "original"))
            val base=protectedDraftBase(vault.read("src/Main.kt"))
            val first=ProtectedPreviewDraft("src/Main.kt",base,"unsaved preview 1")
            val latest=ProtectedPreviewDraft("src/Main.kt",base,"unsaved preview 2")
            ProtectedDraftQueue.enqueue(id,records,first)
            ProtectedDraftQueue.enqueue(id,records,latest)
            // No page coroutine owns this write. A newly opened workspace
            // record sees pending latest or verified durable latest.
            assertEquals(latest,ProtectedDraftQueue.load(id,ProjectRecords(context,id)))
            assertNull(ProtectedDraftQueue.load(otherId,other))
            ProtectedDraftQueue.flush(id)
            val reopened=ProtectedPreviewStore(ProjectRecords(context,id)).read()
            assertEquals(latest,reopened)
            assertEquals("original",vault.read("src/Main.kt"))
            val encrypted=File(context.noBackupFilesDir,"project-history/"+contentId(id.toByteArray())+"/"+protectedDraftSlot)
            assertTrue(encrypted.isFile)
            val raw=encrypted.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(raw.contains(latest.text))
            assertFalse(raw.contains(latest.encode().getValue("text64")))
            // Another exact committed edit changes the base. Recovering the
            // preview must not overwrite or auto-apply that stored version.
            vault.save("src/Main.kt","original","new committed")
            assertFalse(latest.matches(vault.read("src/Main.kt")))
            assertTrue(runCatching{ProtectedDraftQueue.settle(id,records,first)}.isFailure)
            assertTrue(runCatching{ProtectedDraftQueue.clearExact(id,records,first)}.isFailure)
            assertEquals(latest,ProtectedDraftQueue.load(id,records))
            vault.save("recovered.kt",null,latest.text)
            ProtectedDraftQueue.clearExact(id,records,latest)
            assertNull(ProtectedPreviewStore(ProjectRecords(context,id)).read())
            assertEquals("new committed",vault.read("src/Main.kt"))
            assertEquals(latest.text,vault.read("recovered.kt"))
        }finally{
            ProtectedDraftQueue.load(id,records)?.let{ProtectedDraftQueue.clearExact(id,records,it)}
            records.save(protectedDraftSlot,emptyMap());records.save(protectedWorkspaceSlot,emptyMap())
            other.save(protectedDraftSlot,emptyMap())
        }
    }
    @Test fun exactTransientUnicodeRetainedButCannotSaveAsCommittedText()=runBlocking{
        val raw="a\uD800b"
        val draft=ProtectedPreviewDraft("source.kt",protectedDraftBase(null),raw)
        assertEquals(raw,ProtectedPreviewDraft.decode(draft.encode())!!.text)
        assertFalse(wellFormedProtectedText(raw))
        assertTrue(wellFormedProtectedText("a\uD83D\uDE00"))
        assertFalse(protectedDraftBase(null)==protectedDraftBase(""))
    }
}
