package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class OfflineExperiencePersistenceAndroidTest{
    @Test fun protectedDocsAndClipboardPersistAndErasePerWorkspace(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        val other=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            val doc=newLocalDocumentation("Local docs","Local import","Sample Android development notes")
            storeLocalDocumentation(records,listOf(doc))
            assertEquals(listOf(doc),readLocalDocumentation(records))
            assertTrue(readLocalDocumentation(other).isEmpty())
            val clip=addLocalClip(LocalClipState(true,emptyList()),"Sample","val n = 1",true)
            saveLocalClips(records,clip)
            assertEquals(clip,loadLocalClips(records))
            assertEquals(LocalClipState(false,emptyList()),loadLocalClips(other))
            val html=inertDocumentationText("<p>Safe notes</p><script>window.bad=1</script>",true)
            assertTrue(html.contains("Safe notes"));assertFalse(html.contains("window.bad"))
            saveLocalClips(records,LocalClipState(false,emptyList()))
            assertEquals(LocalClipState(false,emptyList()),loadLocalClips(records))
        }finally{storeLocalDocumentation(records,emptyList());saveLocalClips(records,LocalClipState(false,emptyList()))}
    }
}
