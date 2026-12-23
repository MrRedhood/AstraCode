package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AdvancedFilesExperienceAndroidTest{
    @Test fun workspaceAssociationAndReadOnlyArchiveSnapshot(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-files").toFile()
        val name=UUID.randomUUID().toString()
        val preferences=context.getSharedPreferences("advanced-files-tests",Context.MODE_PRIVATE)
        try{
            val initial=WorkspaceFileAssociations(preferences,name)
            initial.set("example.apk",LocalFileAssociation.ARCHIVE)
            assertEquals(LocalFileAssociation.ARCHIVE,WorkspaceFileAssociations(preferences,name).get("next.apk"))
            assertEquals(LocalFileAssociation.DEFAULT,WorkspaceFileAssociations(preferences,name+"other").get("next.apk"))
            val archive=root.resolve("sample.zip")
            fun write(value:String){
                ZipOutputStream(archive.outputStream()).use{out->out.putNextEntry(ZipEntry("src/main.txt"));out.write(value.toByteArray());out.closeEntry()}
            }
            write("old")
            FileManagementSystem(root.toPath()).use{storage->
                val previous=readVirtualArchive(storage,"sample.zip",context.cacheDir)
                assertEquals("old",readVirtualArchive(storage,"sample.zip",context.cacheDir,"src/main.txt",previous.digest).preview)
                assertFalse(root.resolve("src").exists())
                write("new")
                assertThrows(IllegalArgumentException::class.java){readVirtualArchive(storage,"sample.zip",context.cacheDir,"src/main.txt",previous.digest)}
            }
        }finally{root.deleteRecursively()}
    }
}
