package com.astracode.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OfflineDataStudioAndroidTest{
    @Test fun realDesignedDatabaseQueryPlanAndSchemaMigrationRemainCopyBound(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val parent=OfflineDbTable("parents",listOf(OfflineDbColumn("id","INTEGER",true)))
        val child=OfflineDbTable("children",listOf(OfflineDbColumn("id","INTEGER",true),OfflineDbColumn("parent_id","INTEGER",referenceTable="parents",referenceColumn="id"),OfflineDbColumn("label","TEXT")))
        val bytes=createOfflineDatabase(context.cacheDir,listOf(parent,child))
        val file=File.createTempFile("astra-data-test-",".db",context.cacheDir)
        try{
            file.writeBytes(bytes)
            SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
                db.execSQL("INSERT INTO parents (id) VALUES (1)")
                db.execSQL("INSERT INTO children (id,parent_id,label) VALUES (2,1,'demo')")
                db.execSQL("CREATE INDEX idx_child_label ON children (label)")
            }
            val source=file.readBytes();val schema=inspectOfflineDatabase(context.cacheDir,source)
            assertEquals("parents",schema.tables.first{it.name=="children"}.columns.first{it.name=="parent_id"}.referenceTable)
            val result=readOfflineQuery(context.cacheDir,source,"SELECT id,label FROM children WHERE id = ?","2")
            assertEquals(listOf(listOf("2","demo")),result.rows)
            assertTrue(readOfflineQuery(context.cacheDir,source,"SELECT id FROM children WHERE id = ?","2",true).rows.isNotEmpty())
            assertEquals(listOf("label"),schema.indexes.single{it.name=="idx_child_label"}.columns)
            val after=schema.copy(version=2,tables=schema.tables.map{if(it.name=="children")it.copy(columns=it.columns+OfflineDbColumn("note","TEXT"))else it},indexes=schema.indexes+OfflineDbIndex("idx_child_note","children",listOf("note")))
            val diff=offlineCompareSchema(schema,after)
            assertTrue(diff.complete)
            val migrated=migrateSqliteCopy(context.cacheDir,source,diff.migration,2)
            assertEquals("note",inspectOfflineDatabase(context.cacheDir,migrated.output).tables.first{it.name=="children"}.columns.last().name)
            assertTrue(inspectOfflineDatabase(context.cacheDir,migrated.output).indexes.any{it.name=="idx_child_note"})
            assertArrayEquals(source,file.readBytes())
            assertEquals(emptyList<List<String>>(),readOfflineQuery(context.cacheDir,source,"SELECT * FROM children WHERE id = ?","2 OR 1=1").rows)
            val grid=offlineJsonGrid("[{\"name\":\"Ada\",\"role\":\"test\"}]")
            assertEquals(grid,offlineJsonGrid(offlineJsonText(grid)))
        }finally{file.delete()}
    }
}
