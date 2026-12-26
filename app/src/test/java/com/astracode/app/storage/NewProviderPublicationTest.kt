package com.astracode.app.storage

import com.astracode.filesystem.FileEntryType
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.*
import org.junit.Test

class NewProviderPublicationTest {
    private class Document(var path:Path)
    private class Fixture(val root:Path) {
        val stage=".astracode-tmp-test.txt"
        val target="note.txt"
        val content="verified new bytes".toByteArray()
        var writes=0
        var renames=0
        var creates=0
        var afterWrite:()->Unit={}
        var afterRename:()->Unit={}
        var createName=stage
        var renamedName=target
        var hiddenCreateResult:Path?=null
        var listingFailure=false

        fun put(name:String,bytes:ByteArray){Files.write(root.resolve(name),bytes)}
        fun read(name:String)=Files.readAllBytes(root.resolve(name))
        fun names()=Files.list(root).use{paths->paths.map{it.fileName.toString()}.toArray().map{it.toString()}.toSet()}
        fun publish(exact:Boolean=false,aliases:Set<String> = emptySet())=publishNewProviderDocument(
            requestedName=target,
            temporaryName=stage,
            extension="txt",
            matchingChildren={names->
                if(listingFailure)throw IOException("Provider listing unavailable")
                Files.list(root).use{paths->
                    val matches=mutableListOf<ProviderRenameIdentity>()
                    paths.forEach{path->
                        val name=path.fileName.toString()
                        if(name in names)matches+=ProviderRenameIdentity(name,path.toUri().toString(),
                            if(Files.isRegularFile(path))FileEntryType.FILE else FileEntryType.DIRECTORY)
                    }
                    matches
                }
            },
            createTemporary={
                creates++
                Document(hiddenCreateResult?:Files.createFile(root.resolve(createName)))
            },
            identity={it.path.toUri().toString()},
            writeAndVerify={uri->
                writes++
                val path=java.nio.file.Paths.get(java.net.URI(uri))
                Files.write(path,content)
                assertArrayEquals(content,Files.readAllBytes(path))
                afterWrite()
            },
            renameTemporary={document->
                renames++
                document.path=Files.move(document.path,root.resolve(renamedName))
                afterRename()
                true
            },
            verify={uri->assertArrayEquals(content,Files.readAllBytes(java.nio.file.Paths.get(java.net.URI(uri))))},
            exactTargetRequired=exact,additionalTargetAliases=aliases,
        )
    }

    private fun fixture(action:(Fixture)->Unit){
        val dir=Files.createTempDirectory("new-provider-document")
        try{action(Fixture(dir))}finally{dir.toFile().deleteRecursively()}
    }

    private fun failure(message:String,action:()->Unit){
        try{action();fail("Expected provider publication refusal.")}
        catch(expected:IOException){assertTrue(expected.message.orEmpty(),expected.message.orEmpty().contains(message))}
    }

    @Test fun lateDestinationAppearingDuringStagePreventsRenameAndPreservesBothFiles()=fixture{f->
        val outside="outside edit".toByteArray()
        f.afterWrite={f.put(f.target,outside)}
        failure("Destination appeared before publication"){f.publish()}
        assertEquals(0,f.renames)
        assertArrayEquals(outside,f.read(f.target))
        assertArrayEquals(f.content,f.read(f.stage))
    }

    @Test fun competingMimeSuffixNamePreventsNewStageCreation()=fixture{f->
        f.put(f.target+".txt",byteArrayOf(4,5))
        failure("Destination appeared before publication"){f.publish()}
        assertEquals(0,f.creates)
        assertArrayEquals(byteArrayOf(4,5),f.read(f.target+".txt"))
    }

    @Test fun unavailableListingDoesNotMeanAnEmptyFolder()=fixture{f->
        f.listingFailure=true
        failure("listing unavailable"){f.publish()}
        assertEquals(0,f.creates)
        assertTrue(f.names().isEmpty())
    }

    @Test fun wrongCreatedIdentityIsNeverOpenedForWriting()=fixture{f->
        val unrelated=f.root.resolve("unrelated.txt")
        val outside=byteArrayOf(9,7)
        Files.write(unrelated,outside)
        f.hiddenCreateResult=unrelated
        failure("exact temporary"){f.publish()}
        assertEquals(0,f.writes)
        assertArrayEquals(outside,f.read("unrelated.txt"))
    }

    @Test fun wrongRenameIdentityFailsEvenWhenRequestedFileHasIdenticalBytes()=fixture{f->
        f.renamedName="note (1).txt"
        f.afterRename={f.put(f.target,f.content)}
        failure("exact published"){f.publish()}
        assertArrayEquals(f.content,f.read(f.renamedName))
        assertArrayEquals(f.content,f.read(f.target))
    }

    @Test fun legitimateAppendedExtensionsAndChangedRenameUriAreAccepted()=fixture{f->
        f.createName=f.stage+".txt"
        f.renamedName=f.target+".txt"
        assertEquals(f.renamedName,f.publish())
        assertArrayEquals(f.content,f.read(f.renamedName))
        assertEquals(setOf(f.renamedName),f.names())
    }

    @Test fun successfulRenameNeverDeletesAReusedTemporaryName()=fixture{f->
        val outside="new outside temporary document".toByteArray()
        f.afterRename={f.put(f.stage,outside)}
        assertEquals(f.target,f.publish())
        assertArrayEquals(f.content,f.read(f.target))
        assertArrayEquals(outside,f.read(f.stage))
    }
    @Test fun exactCreationRefusesPotentialNormalizedAliasBeforeStaging()=fixture{f->
        val alias="canonical-note.txt"
        val outside="existing normalized bytes".toByteArray()
        f.put(alias,outside)
        failure("Destination appeared"){f.publish(exact=true,aliases=setOf(alias))}
        assertEquals(0,f.creates)
        assertArrayEquals(outside,f.read(alias))
        assertEquals(setOf(alias),f.names())
    }

    @Test fun exactCreationRefusesLateAliasAndRetainsStage()=fixture{f->
        val alias="canonical-note.txt"
        val outside="late competing bytes".toByteArray()
        f.afterWrite={f.put(alias,outside)}
        failure("Destination appeared"){f.publish(exact=true,aliases=setOf(alias))}
        assertEquals(0,f.renames)
        assertArrayEquals(outside,f.read(alias))
        assertArrayEquals(f.content,f.read(f.stage))
    }

    @Test fun exactCreationNeverClaimsSuccessForProviderRenamedAlias()=fixture{f->
        f.renamedName=f.target+".txt"
        failure("exact requested name was not created"){f.publish(exact=true)}
        assertArrayEquals(f.content,f.read(f.renamedName))
        assertEquals(setOf(f.renamedName),f.names())
    }

    @Test fun exactCreationStillAcceptsVerifiedExactName()=fixture{f->
        assertEquals(f.target,f.publish(exact=true))
        assertArrayEquals(f.content,f.read(f.target))
        assertEquals(setOf(f.target),f.names())
    }
}
