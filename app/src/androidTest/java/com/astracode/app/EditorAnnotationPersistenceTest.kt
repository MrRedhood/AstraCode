package com.astracode.app
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
class EditorAnnotationPersistenceTest{
    @Test fun encryptedNotesPersistAndRemainInOwningWorkspace(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val first=UUID.randomUUID().toString();val other=UUID.randomUUID().toString()
        val records=ProjectRecords(context,first)
        try{
            val item=EditorAnnotationStore.add(records,"Main.kt",2,"first\nsecond","TODO","Review this local line")
            val reopened=ProjectRecords(context,first)
            assertEquals(item,EditorAnnotationStore.all(reopened).single())
            assertTrue(EditorAnnotationStore.all(ProjectRecords(context,other)).isEmpty())
            assertFalse(item.matches("different"))
            EditorAnnotationStore.reanchor(reopened,item.id,"Main.kt",1,"updated")
            assertTrue(EditorAnnotationStore.all(reopened).single().matches("updated"))
            EditorAnnotationStore.remove(reopened,item.id)
            assertTrue(EditorAnnotationStore.all(records).isEmpty())
        }finally{records.save("editor-annotations",emptyMap())}
    }
}
