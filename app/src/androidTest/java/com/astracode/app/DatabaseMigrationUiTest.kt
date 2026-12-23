package com.astracode.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DatabaseMigrationUiTest {
    @Test fun realSqliteMigrationProducesVerifiedSeparateCopyAndFailureDoesNotChangeOriginal() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val originalFile=File.createTempFile("migration-original-",".db",context.cacheDir)
        val export=File.createTempFile("migration-output-",".db",context.cacheDir)
        try {
            SQLiteDatabase.openOrCreateDatabase(originalFile,null).use { db ->
                db.disableWriteAheadLogging()
                db.execSQL("CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT NOT NULL)")
                db.execSQL("INSERT INTO items (id,label) VALUES (1,'old')")
                db.version=1
            }
            val original=originalFile.readBytes()
            val migrated=migrateSqliteCopy(context.cacheDir,original,
                "ALTER TABLE items ADD COLUMN archived INTEGER DEFAULT 0; UPDATE items SET label='new' WHERE id=1;",2)
            assertEquals(1,migrated.fromVersion);assertEquals(2,migrated.toVersion)
            assertEquals(contentId(original),migrated.originalSha)
            assertArrayEquals(original,originalFile.readBytes())
            export.writeBytes(migrated.output)
            SQLiteDatabase.openDatabase(export.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                assertEquals(2,db.version)
                db.rawQuery("SELECT label,archived FROM items WHERE id=1",null).use { cursor ->
                    assertTrue(cursor.moveToFirst());assertEquals("new",cursor.getString(0));assertEquals(0,cursor.getInt(1))
                }
            }
            assertTrue(runCatching { migrateSqliteCopy(context.cacheDir,original,"UPDATE items SET label='should rollback'; ALTER TABLE missing ADD COLUMN test INTEGER;",2) }.isFailure)
            assertTrue(runCatching { migrateSqliteCopy(context.cacheDir,original,"DELETE FROM items;",1) }.isFailure)
            assertArrayEquals(original,originalFile.readBytes())
            val wal=original.copyOf().apply { this[18]=2 }
            assertTrue(runCatching { requireStandaloneSqlite(wal) }.isFailure)
        } finally { originalFile.delete();export.delete() }
    }
}
