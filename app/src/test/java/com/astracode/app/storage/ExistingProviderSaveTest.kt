package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceTextConflictException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class ExistingProviderSaveTest {
    private data class Node(val name:String,val uri:String,val file:Path,val type:FileEntryType=FileEntryType.FILE)
    private class Fixture(val root:Path){
        val name="note.txt"
        val backupName=".astracode-backup-test.txt"
        val old="previous exact bytes".toByteArray()
        val desired="saved draft".toByteArray()
        val outside="unrelated external edit".toByteArray()
        private var serial=0
        val nodes=mutableListOf<Node>()
        val original=put(name,old)
        val writes=mutableListOf<String>()
        val refreshed=mutableListOf<String?>()
        val retained=mutableListOf<String>()
        var creates=0
        var actualBackupName=backupName
        var returnedBackupUri:String?=null
        var newBackupType=FileEntryType.FILE
        var listingUnavailable=false
        var afterBackupWrite:()->Unit={}
        var afterTargetWrite:()->Unit={}
        var afterVerify:(String)->Unit={}
        private fun byUri(uri:String)=nodes.firstOrNull{it.uri==uri}?:throw IOException("Unknown provider identity")

        fun put(name:String,data:ByteArray,type:FileEntryType=FileEntryType.FILE):Node{
            val id=++serial
            return Node(name,"content://fixture/document/$id",root.resolve("document-$id"),type).also{
                Files.write(it.file,data)
                nodes+=it
            }
        }
        fun data(node:Node)=Files.readAllBytes(node.file)
        fun backup()=nodes.single{it.name==actualBackupName}
        fun replaceOriginal(data:ByteArray):Node{
            nodes.remove(original)
            return put(name,data)
        }
        private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        fun save(replacement:ByteArray=desired,expected:String?=digest(old))=saveExistingProviderDocument(
            path="nested/$name",name=name,originalUri=original.uri,backupName=backupName,
            backupParentPath="",extension="txt",desiredBytes=replacement,expectedSourceSha256=expected,
            matchingChildren={names->
                if(listingUnavailable)throw IOException("Provider listing unavailable")
                nodes.filter{it.name in names}.map{ProviderRenameIdentity(it.name,it.uri,it.type)}
            },
            read={uri->data(byUri(uri))},
            createBackup={creates++;returnedBackupUri?:put(actualBackupName,byteArrayOf(),newBackupType).uri},
            canWrite={true},
            write={uri,bytes->
                writes+=uri
                Files.write(byUri(uri).file,bytes)
                if(uri==original.uri)afterTargetWrite() else afterBackupWrite()
            },
            verify={uri,expectedBytes->
                if(!data(byUri(uri)).contentEquals(expectedBytes))throw IOException("Byte verification failed.")
                afterVerify(uri)
            },
            refreshUncertain={refreshed+=it},
            recoveryRetained={retained+=it},
        )
    }
    private fun fixture(action:(Fixture)->Unit){
        val dir=Files.createTempDirectory("existing-provider-document")
        try{action(Fixture(dir))}finally{dir.toFile().deleteRecursively()}
    }
    private fun failure(action:()->Unit):IOException{
        try{action()}catch(error:IOException){return error}
        throw AssertionError("Expected refusal or unverified save")
    }

    @Test fun successfulSaveRetainsExactEarlierBytesAtActualRootName()=fixture{f->
        f.actualBackupName=f.backupName+".txt"
        assertEquals(f.name,f.save())
        assertArrayEquals(f.desired,f.data(f.original))
        assertArrayEquals(f.old,f.data(f.backup()))
        assertEquals(listOf(f.backup().uri,f.original.uri),f.writes)
        assertEquals(listOf(f.actualBackupName),f.retained)
        assertTrue(f.refreshed.isEmpty())
    }

    @Test fun identicalSaveDoesNotCreateAnotherRecoveryOrWrite()=fixture{f->
        assertEquals(f.name,f.save(replacement=f.old))
        assertEquals(0,f.creates)
        assertTrue(f.writes.isEmpty())
        assertTrue(f.retained.isEmpty())
    }

    @Test fun staleEditorDigestAndDuplicateTargetFailBeforeCreatingOrWriting()=fixture{f->
        assertTrue(failure{f.save(expected="0".repeat(64))} is WorkspaceTextConflictException)
        val duplicate=f.put(f.name,f.outside)
        assertTrue(failure{f.save()} is WorkspaceTextConflictException)
        assertEquals(0,f.creates)
        assertTrue(f.writes.isEmpty())
        assertArrayEquals(f.old,f.data(f.original))
        assertArrayEquals(f.outside,f.data(duplicate))
    }

    @Test fun wrongBackupUriNeverOpenedForWriting()=fixture{f->
        f.returnedBackupUri=f.original.uri
        assertTrue(failure{f.save()} is WorkspaceTextConflictException)
        assertTrue(f.writes.isEmpty())
        assertArrayEquals(f.old,f.data(f.original))
    }

    @Test fun providerReturningDirectoryInsteadOfRecoveryIsNeverOpened()=fixture{f->
        f.newBackupType=FileEntryType.DIRECTORY
        failure{f.save()}
        assertTrue(f.writes.isEmpty())
        assertArrayEquals(f.old,f.data(f.original))
        assertEquals(FileEntryType.DIRECTORY,f.backup().type)
    }

    @Test fun occupiedMimeSuffixedBackupNameAndUnavailableListingNeverPermitWrite()=fixture{f->
        val competing=f.put(f.backupName+".txt",f.outside)
        failure{f.save(expected=null)}
        f.listingUnavailable=true
        failure{f.save()}
        assertEquals(0,f.creates)
        assertTrue(f.writes.isEmpty())
        assertArrayEquals(f.outside,f.data(competing))
        assertArrayEquals(f.old,f.data(f.original))
    }

    @Test fun externalEditAfterRecoveryPreventsTargetWriteAndReportsActualRetainedPath()=fixture{f->
        f.actualBackupName=f.backupName+".txt"
        f.afterBackupWrite={Files.write(f.original.file,f.outside)}
        val problem=failure{f.save()}
        assertTrue(problem is WorkspaceTextConflictException)
        assertTrue(problem.message.orEmpty().contains("verified earlier copy remains at '${f.actualBackupName}'"))
        assertArrayEquals(f.outside,f.data(f.original))
        assertArrayEquals(f.old,f.data(f.backup()))
        assertEquals(listOf(f.backup().uri),f.writes)
        assertEquals(listOf(f.actualBackupName),f.refreshed)
        assertTrue(f.retained.isEmpty())
    }

    @Test fun partialWriteWithConcurrentExternalEditIsNeverRolledBack()=fixture{f->
        f.afterTargetWrite={
            Files.write(f.original.file,f.outside)
            throw IOException("Write stream failed after external update")
        }
        val problem=failure{f.save()}
        assertTrue(problem is WorkspaceTextConflictException)
        assertTrue(problem.message.orEmpty().contains("No automatic restoration or deletion"))
        assertTrue(problem.message.orEmpty().contains("verified earlier copy remains"))
        assertArrayEquals(f.outside,f.data(f.original))
        assertArrayEquals(f.old,f.data(f.backup()))
        assertEquals(listOf(f.backup().uri,f.original.uri),f.writes)
        assertTrue(f.retained.isEmpty())
    }

    @Test fun replacedTargetIdentityCannotPassEvenWithIdenticalDesiredBytes()=fixture{f->
        lateinit var replacement:Node
        f.afterTargetWrite={replacement=f.replaceOriginal(f.desired)}
        val problem=failure{f.save(expected=null)}
        assertFalse(problem is WorkspaceTextConflictException)
        assertTrue(problem.message.orEmpty().contains("could not be verified"))
        assertArrayEquals(f.desired,f.data(replacement))
        assertArrayEquals(f.old,f.data(f.backup()))
        assertEquals(2,f.writes.size)
        assertTrue(f.retained.isEmpty())
    }

    @Test fun replacedRecoveryIdentityIsNotDeletedOrClaimedVerified()=fixture{f->
        lateinit var outsider:Node
        f.afterTargetWrite={
            f.nodes.remove(f.backup())
            outsider=f.put(f.actualBackupName,f.outside)
        }
        val problem=failure{f.save()}
        assertFalse(problem.message.orEmpty().contains("verified earlier copy remains"))
        assertTrue(problem.message.orEmpty().contains("current contents could not be confirmed"))
        assertArrayEquals(f.outside,f.data(outsider))
        assertArrayEquals(f.desired,f.data(f.original))
        assertEquals(2,f.writes.size)
        assertTrue(f.retained.isEmpty())
    }

    @Test fun corruptedRecoveryBytesNeverPermitTargetWrite()=fixture{f->
        f.afterBackupWrite={Files.write(f.backup().file,f.outside)}
        val problem=failure{f.save()}
        assertTrue(problem is WorkspaceTextConflictException)
        assertFalse(problem.message.orEmpty().contains("verified earlier copy remains"))
        assertArrayEquals(f.outside,f.data(f.backup()))
        assertArrayEquals(f.old,f.data(f.original))
        assertEquals(1,f.writes.size)
    }

    @Test fun cancelledWriteRetainsRecoveryAndDoesNotRetryOrRestore()=fixture{f->
        f.afterTargetWrite={throw CancellationException("Cancelled")}
        val error=runCatching{f.save()}.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(error!!.suppressed.any{it.message.orEmpty().contains("No automatic restoration or deletion")})
        assertArrayEquals(f.old,f.data(f.backup()))
        assertEquals(2,f.writes.size)
        assertTrue(f.retained.isEmpty())
    }
}
