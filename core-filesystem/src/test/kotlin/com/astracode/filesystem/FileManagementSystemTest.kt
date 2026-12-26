package com.astracode.filesystem

import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

class FileManagementSystemTest {
    @Test
    fun freshReadBypassesMetadataCacheForSameSizeSameTimestampExternalEdit() {
        FileManagementSystem(temporaryDirectory).use { storage ->
            storage.writeText("important.kt","val a = 1")
            val target = temporaryDirectory.resolve("important.kt")
            val timestamp = java.nio.file.Files.getLastModifiedTime(target)
            assertEquals("val a = 1",storage.readText("important.kt").text)
            java.nio.file.Files.write(target,"val a = 2".toByteArray())
            java.nio.file.Files.setLastModifiedTime(target,timestamp)
            assertEquals("val a = 2",storage.readTextFresh("important.kt").text)
            assertEquals("val a = 2",storage.readText("important.kt").text)
        }
    }

    @Test
    fun conditionalTextSaveRejectsSameSizeAndTimestampEditAndMissingFileWithoutPublication(){
        FileManagementSystem(temporaryDirectory).use{storage->
            storage.writeText("Target.kt","val x=1")
            val target=temporaryDirectory.resolve("Target.kt")
            val timestamp=Files.getLastModifiedTime(target)
            val baseline=storage.readTextFresh("Target.kt")
            val expected=checkNotNull(baseline.sourceSha256)
            Files.write(target,"val x=2".toByteArray())
            Files.setLastModifiedTime(target,timestamp)
            assertFailsWith<WorkspaceTextConflictException>{storage.writeTextIfUnchanged("Target.kt","val x=3",expected)}
            assertEquals("val x=2",Files.readString(target))
            assertEquals(listOf("Target.kt"),storage.listDirectory().map{it.path})
            Files.delete(target)
            assertFailsWith<WorkspaceTextConflictException>{storage.writeTextIfUnchanged("Target.kt","val x=4",expected)}
            assertFalse(Files.exists(target))
            assertTrue(storage.listDirectory().isEmpty())
        }
    }

    @Test
    fun conditionalTextSaveDetectsRawBomAndRepairDriftButRetainsExistingCanonicalSave(){
        FileManagementSystem(temporaryDirectory).use{storage->
            val target=temporaryDirectory.resolve("Raw.txt")
            val normal="same".toByteArray()
            val bom=byteArrayOf(0xef.toByte(),0xbb.toByte(),0xbf.toByte())
            Files.write(target,normal)
            val clean=storage.readTextFresh("Raw.txt")
            Files.write(target,bom+normal)
            val withBom=storage.readTextFresh("Raw.txt")
            assertEquals(clean.text,withBom.text)
            assertTrue(withBom.hadLeadingBom)
            assertFailsWith<WorkspaceTextConflictException>{
                storage.writeTextIfUnchanged("Raw.txt","draft",checkNotNull(clean.sourceSha256))
            }
            assertContentEquals(bom+normal,Files.readAllBytes(target))
            // An unchanged originally reviewed BOM may still be saved as canonical UTF-8.
            val canonical=storage.writeTextIfUnchanged("Raw.txt","draft",checkNotNull(withBom.sourceSha256))
            assertContentEquals("draft".toByteArray(),Files.readAllBytes(target))
            assertEquals(canonical.persistedSha256,storage.readTextFresh("Raw.txt").sourceSha256)

            Files.write(target,byteArrayOf(0xff.toByte()))
            val repaired=storage.readTextFresh("Raw.txt")
            assertTrue(repaired.wasRepaired)
            Files.write(target,byteArrayOf(0xfe.toByte()))
            assertEquals(repaired.text,storage.readTextFresh("Raw.txt").text)
            assertFailsWith<WorkspaceTextConflictException>{
                storage.writeTextIfUnchanged("Raw.txt","reviewed edit",checkNotNull(repaired.sourceSha256))
            }
            assertContentEquals(byteArrayOf(0xfe.toByte()),Files.readAllBytes(target))
            val fresh=storage.readTextFresh("Raw.txt")
            storage.writeTextIfUnchanged("Raw.txt","canonical repair",checkNotNull(fresh.sourceSha256))
            assertContentEquals("canonical repair".toByteArray(),Files.readAllBytes(target))
        }
    }

    @Test
    fun conditionalTextSaveRefusesRedirectedTargetAndAllowsSuccessiveExactSaves(){
        val root=temporaryDirectory.resolve("project")
        Files.createDirectories(root)
        val outside=temporaryDirectory.resolve("outside.txt")
        Files.write(outside,"outside".toByteArray())
        FileManagementSystem(root).use{storage->
            storage.writeText("Target.txt","first")
            val initial=checkNotNull(storage.readTextFresh("Target.txt").sourceSha256)
            val next=storage.writeTextIfUnchanged("Target.txt","second",initial)
            val final=storage.writeTextIfUnchanged("Target.txt","third",checkNotNull(next.persistedSha256))
            assertEquals(final.persistedSha256,storage.readTextFresh("Target.txt").sourceSha256)
            Files.delete(root.resolve("Target.txt"))
            val linked=runCatching{Files.createSymbolicLink(root.resolve("Target.txt"),outside)}.isSuccess
            assumeTrue(linked)
            assertFailsWith<WorkspaceTextConflictException>{
                storage.writeTextIfUnchanged("Target.txt","not outside",checkNotNull(final.persistedSha256))
            }
            assertEquals("outside",Files.readString(outside))
            assertTrue(Files.isSymbolicLink(root.resolve("Target.txt")))
        }
    }

    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun `listing stays available during atomic saves`() {
        FileManagementSystem(temporaryDirectory.resolve("live")).use { files ->
            files.writeText("README.txt", "original")
            files.writeText("stable.txt", "unchanged")
            val start = java.util.concurrent.CountDownLatch(1)
            val writer = java.util.concurrent.FutureTask<Unit> {
                start.await()
                repeat(80) { files.writeText("README.txt", "edit " + it) }
            }
            val thread = Thread(writer)
            thread.start()
            start.countDown()
            try {
                repeat(160) {
                    val visible = files.listDirectory().map { it.name }
                    assertTrue("stable.txt" in visible)
                    assertTrue("README.txt" in visible)
                }
            } finally {
                writer.get(15, java.util.concurrent.TimeUnit.SECONDS)
            }
            assertEquals("edit 79", files.readText("README.txt").text)
            assertEquals(2, files.listDirectory().size)
        }
    }

    @Test
    fun `writes reads lists moves and deletes workspace files`() {
        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            val events = mutableListOf<FileChangeEvent>()
            fileSystem.addChangeListener(events::add).use {
                val saved = fileSystem.writeText("src/Main.kt", "fun main() = println(\"hi\")")
                assertEquals("fun main() = println(\"hi\")", saved.persistedText)
                assertEquals(saved.persistedText, fileSystem.readText("src/Main.kt").text)
                assertEquals(FileEntryType.DIRECTORY, fileSystem.listDirectory().single().type)
                assertEquals("Main.kt", fileSystem.listDirectory("src").single().name)

                fileSystem.move("src/Main.kt", "src/App.kt")
                assertFalse(fileSystem.exists("src/Main.kt"))
                assertTrue(fileSystem.exists("src/App.kt"))
                assertEquals(FileChangeType.MOVED, events.last().type)
                assertEquals("src/Main.kt", events.last().previousPath)

                fileSystem.delete("src/App.kt")
                fileSystem.delete("src")
                assertTrue(fileSystem.listDirectory().isEmpty())
            }
        }
    }

    @Test
    fun `directory listings include dotfiles and count direct files and folders`() {
        val workspace = temporaryDirectory.resolve("workspace")
        Files.createDirectories(workspace.resolve("app/src"))
        Files.createDirectories(workspace.resolve("empty"))
        Files.writeString(workspace.resolve(".gitignore"), "build/")
        Files.writeString(workspace.resolve("README.txt"), "readme")
        Files.writeString(workspace.resolve("app/build.gradle.kts"), "plugins {}")
        Files.writeString(workspace.resolve("app/src/Main.kt"), "fun main() = Unit")
        Files.writeString(workspace.resolve("app/src/.env"), "TOKEN=original")

        FileManagementSystem(workspace).use { fileSystem ->
            assertEquals(
                setOf(".gitignore", "README.txt", "app", "empty"),
                fileSystem.listDirectory().map { it.name }.toSet(),
            )
            assertEquals(4, fileSystem.listDirectory().size)
            assertEquals(2, fileSystem.listDirectory("app").size)
            assertEquals(2, fileSystem.listDirectory("app/src").size)
            assertEquals(0, fileSystem.listDirectory("empty").size)
            assertEquals("TOKEN=original", fileSystem.readText("app/src/.env").text)

            fileSystem.writeText("app/src/.env", "TOKEN=updated")
            assertEquals("TOKEN=updated", fileSystem.readText("app/src/.env").text)
        }
    }

    @Test
    fun `read buffer allocations are capped before opening files`() {
        val excessiveBuffer = FileSystemOptions.MAX_READ_BUFFER_SIZE_BYTES + 1
        assertFailsWith<IllegalArgumentException> {
            FileSystemOptions(defaultReadBufferSize = excessiveBuffer)
        }

        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            assertFailsWith<IllegalArgumentException> {
                fileSystem.readText("missing.txt", excessiveBuffer)
            }
        }
    }

    @Test
    fun `malformed UTF8 is repaired then saved as canonical UTF8`() {
        val workspace = temporaryDirectory.resolve("workspace")
        Files.createDirectories(workspace)
        val malformed = byteArrayOf('a'.code.toByte(), 0xE2.toByte(), 0x82.toByte(), 'b'.code.toByte())
        Files.write(workspace.resolve("broken.txt"), malformed)

        FileManagementSystem(workspace, FileSystemOptions(defaultReadBufferSize = 1)).use { fileSystem ->
            val loaded = fileSystem.readText("broken.txt")
            assertEquals("a\uFFFD" + "b", loaded.text)
            assertTrue(loaded.wasRepaired)
            assertEquals(1L, loaded.repairedSpans.single().documentByteOffset)
            assertEquals(1L, loaded.repairedSpans.single().sourceByteOffset)

            val saved = fileSystem.writeText("broken.txt", loaded.text)
            assertEquals(0, saved.replacedUnpairedSurrogateCount)
            assertContentEquals(
                byteArrayOf('a'.code.toByte(), 0xEF.toByte(), 0xBF.toByte(), 0xBD.toByte(), 'b'.code.toByte()),
                Files.readAllBytes(workspace.resolve("broken.txt")),
            )
            assertFalse(fileSystem.readText("broken.txt").wasRepaired)
        }
    }

    @Test
    fun `zero repair span budget still reports malformed text as repaired`() {
        val workspace = temporaryDirectory.resolve("workspace")
        Files.createDirectories(workspace)
        Files.write(workspace.resolve("broken.txt"), byteArrayOf(0x80.toByte()))

        FileManagementSystem(
            workspace,
            FileSystemOptions(maxRepairSpans = 0),
        ).use { fileSystem ->
            val snapshot = fileSystem.readText("broken.txt")
            assertEquals("\uFFFD", snapshot.text)
            assertTrue(snapshot.repairedSpans.isEmpty())
            assertTrue(snapshot.repairedSpansTruncated)
            assertTrue(snapshot.wasRepaired)
        }
    }

    @Test
    fun `BOM is omitted from the in-memory text and canonical save`() {
        val workspace = temporaryDirectory.resolve("workspace")
        Files.createDirectories(workspace)
        Files.write(workspace.resolve("bom.txt"), byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "ok".toByteArray())

        FileManagementSystem(workspace).use { fileSystem ->
            val snapshot = fileSystem.readText("bom.txt")
            assertTrue(snapshot.hadLeadingBom)
            assertEquals("ok", snapshot.text)
            fileSystem.writeText("bom.txt", snapshot.text)
            assertContentEquals("ok".toByteArray(), Files.readAllBytes(workspace.resolve("bom.txt")))
        }
    }

    @Test
    fun `rejects absolute and parent traversal paths`() {
        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            assertFailsWith<SecurityException> { fileSystem.readText("../outside.txt") }
            assertFailsWith<SecurityException> { fileSystem.writeText("../../outside.txt", "bad") }
            assertFailsWith<SecurityException> { fileSystem.readText(temporaryDirectory.resolve("outside.txt").toString()) }
            assertFailsWith<SecurityException> { fileSystem.readText("..\\\\outside.txt") }
        }
    }

    @Test
    fun `refuses symlinks rather than following them outside the workspace`() {
        val workspace = temporaryDirectory.resolve("workspace")
        Files.createDirectories(workspace)
        val outside = temporaryDirectory.resolve("outside.txt")
        Files.writeString(outside, "secret")
        try {
            Files.createSymbolicLink(workspace.resolve("escape.txt"), outside)
        } catch (_: UnsupportedOperationException) {
            assumeTrue(false, "Symbolic links are unavailable")
        } catch (_: IOException) {
            assumeTrue(false, "Symbolic link permission is unavailable")
        }

        FileManagementSystem(workspace).use { fileSystem ->
            assertFailsWith<SecurityException> { fileSystem.readText("escape.txt") }
            assertFailsWith<SecurityException> { fileSystem.readTextFresh("escape.txt") }
            assertFailsWith<SecurityException> { fileSystem.readBytes("escape.txt") }
            assertEquals(FileEntryType.SYMBOLIC_LINK, fileSystem.listDirectory().single().type)
        }
    }

    @Test
    fun `a workspace root replaced by a symbolic link refuses every new publication`() {
        val workspace=Files.createDirectory(temporaryDirectory.resolve("root"))
        val moved=temporaryDirectory.resolve("retained-original")
        val outside=Files.createDirectory(temporaryDirectory.resolve("unrelated"))
        Files.writeString(workspace.resolve("original.txt"),"original bytes")
        Files.writeString(outside.resolve("untouched.txt"),"unrelated private bytes")
        FileManagementSystem(workspace).use { storage ->
            val originalDigest=checkNotNull(storage.readTextFresh("original.txt").sourceSha256)
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener(events::add).use {
                Files.move(workspace,moved)
                assumeTrue(runCatching{Files.createSymbolicLink(workspace,outside)}.isSuccess,
                    "Symbolic links unavailable")
                // A post-publication exception alone is not enough: the
                // original adapter creates nested parent paths below a
                // redirected root before rejecting the resulting path.
                assertFailsWith<SecurityException>{storage.createDirectory("newfolder/deep")}
                assertEquals(listOf("untouched.txt"),Files.newDirectoryStream(outside).use{s->s.map{it.fileName.toString()}.sorted()})
                assertFailsWith<SecurityException>{storage.writeText("new.txt","would escape")}
                assertFailsWith<SecurityException>{storage.writeBytes("new.bin",byteArrayOf(1,2))}
                assertFailsWith<SecurityException>{storage.createDirectory("newfolder")}
                assertFailsWith<SecurityException>{storage.exists("")}
                assertFailsWith<SecurityException>{storage.listDirectory()}
                assertFailsWith<SecurityException>{storage.scanTree(0)}
                assertFailsWith<WorkspaceTextConflictException>{
                    storage.writeTextIfUnchanged("original.txt","would escape",originalDigest)
                }
                assertFailsWith<SecurityException>{storage.delete("untouched.txt")}
                assertEquals(listOf("untouched.txt"),Files.newDirectoryStream(outside).use{s->s.map{it.fileName.toString()}.sorted()})
                assertEquals("unrelated private bytes",Files.readString(outside.resolve("untouched.txt")))
                assertEquals("original bytes",Files.readString(moved.resolve("original.txt")))
                assertTrue(events.isEmpty())
                // Restoring the identical opened directory is safe. The normal
                // adapter still reads, writes and publishes change events.
                Files.delete(workspace)
                Files.move(moved,workspace)
                assertEquals("original bytes",storage.readTextFresh("original.txt").text)
                storage.writeText("new.txt","inside original")
                assertEquals("inside original",Files.readString(workspace.resolve("new.txt")))
                assertEquals("new.txt",events.single().path)
                assertEquals(listOf("untouched.txt"),Files.newDirectoryStream(outside).use{s->s.map{it.fileName.toString()}.sorted()})
            }
        }
    }

    @Test
    fun `a workspace root renamed and replaced by another directory refuses stale access`() {
        val workspace=Files.createDirectory(temporaryDirectory.resolve("root"))
        val retained=temporaryDirectory.resolve("retained")
        val key=Files.readAttributes(workspace,java.nio.file.attribute.BasicFileAttributes::class.java).fileKey()
        assumeTrue(key!=null,"Filesystem does not expose a root identity")
        Files.writeString(workspace.resolve("original.txt"),"original")
        FileManagementSystem(workspace).use { storage ->
            Files.move(workspace,retained)
            Files.createDirectory(workspace)
            Files.writeString(workspace.resolve("other.txt"),"unrelated")
            val newKey=Files.readAttributes(workspace,java.nio.file.attribute.BasicFileAttributes::class.java).fileKey()
            assumeTrue(newKey!=null&&newKey!=key,"Distinct directory identity not available")
            assertFailsWith<SecurityException>{storage.readText("other.txt")}
            assertFailsWith<SecurityException>{storage.writeText("new.txt","stale")}
            assertFailsWith<SecurityException>{storage.writeBytes("new.bin",byteArrayOf(1))}
            assertFailsWith<SecurityException>{storage.delete("other.txt")}
            assertEquals("unrelated",Files.readString(workspace.resolve("other.txt")))
            assertEquals(listOf("other.txt"),Files.newDirectoryStream(workspace).use{s->s.map{it.fileName.toString()}.sorted()})
            assertEquals("original",Files.readString(retained.resolve("original.txt")))
        }
    }

    @Test
    fun `a redirected ancestor also blocks the pinned workspace root`() {
        val parent=Files.createDirectory(temporaryDirectory.resolve("parent"))
        val workspace=Files.createDirectory(parent.resolve("root"))
        val retained=temporaryDirectory.resolve("retained")
        val outside=Files.createDirectories(temporaryDirectory.resolve("outside/root"))
        Files.writeString(outside.resolve("sentinel.txt"),"unchanged")
        FileManagementSystem(workspace).use { storage ->
            Files.move(parent,retained)
            assumeTrue(runCatching{Files.createSymbolicLink(parent,outside.parent)}.isSuccess,
                "Symbolic links unavailable")
            assertFailsWith<SecurityException>{storage.listDirectory()}
            assertFailsWith<SecurityException>{storage.writeText("new.txt","would escape")}
            assertEquals("unchanged",Files.readString(outside.resolve("sentinel.txt")))
            assertEquals(listOf("sentinel.txt"),Files.newDirectoryStream(outside).use{s->s.map{it.fileName.toString()}.sorted()})
        }
    }

    @Test
    fun `create text is exact and never replaces an occupied destination`() {
        FileManagementSystem(temporaryDirectory).use{storage->
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener(events::add).use{
                val created=storage.writeTextIfAbsent("Dockerfile","FROM example")
                assertEquals("Dockerfile",created.path)
                assertEquals("FROM example",storage.readTextFresh("Dockerfile").text)
                assertEquals(FileChangeType.CREATED,events.single().type)
                assertFailsWith<java.nio.file.FileAlreadyExistsException>{
                    storage.writeTextIfAbsent("Dockerfile","must not overwrite")
                }
                assertEquals("FROM example",Files.readString(temporaryDirectory.resolve("Dockerfile")))
                assertEquals(listOf("Dockerfile"),storage.listDirectory().map{it.name})
                assertEquals(1,events.size)
            }
        }
    }

    @Test
    fun `new-file creation refuses a competing writer after initial absence`() {
        FileManagementSystem(temporaryDirectory).use{storage->
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener{event->
                events+=event
                if(event.type==FileChangeType.DIRECTORY_CREATED&&event.path=="src")
                    Files.writeString(temporaryDirectory.resolve("src/Main.kt"),"competing writer")
            }.use{
                assertFailsWith<java.nio.file.FileAlreadyExistsException>{
                    storage.writeTextIfAbsent("src/Main.kt","must not overwrite")
                }
                assertEquals("competing writer",Files.readString(temporaryDirectory.resolve("src/Main.kt")))
                assertEquals(listOf(FileChangeType.DIRECTORY_CREATED),events.map{it.type})
                assertEquals(listOf("Main.kt"),storage.listDirectory("src").map{it.name})
            }
        }
    }

    @Test
    fun `native no-replace publish refuses a target created after staging`() {
        val stage=Files.createTempFile(temporaryDirectory,".stage-",".tmp")
        Files.writeString(stage,"verified staged bytes")
        val target=temporaryDirectory.resolve("target")
        Files.writeString(target,"competing bytes")
        assertFailsWith<java.nio.file.FileAlreadyExistsException>{publishNewWorkspaceFile(stage,target,"verified staged bytes".toByteArray())}
        assertEquals("competing bytes",Files.readString(target))
        assertEquals("verified staged bytes",Files.readString(stage))
        Files.delete(target)
        publishNewWorkspaceFile(stage,target,"verified staged bytes".toByteArray())
        assertTrue(Files.isSameFile(stage,target))
        assertEquals("verified staged bytes",Files.readString(target))
        Files.delete(stage)
        assertEquals("verified staged bytes",Files.readString(target))
    }

    @Test
    fun `denied native hard link falls back to exclusive verified creation`() {
        val content="line π😀\n".repeat(10000)
        var denied=0
        FileManagementSystem(temporaryDirectory,FileSystemOptions(),true,{stage,target,bytes,check->
            publishNewWorkspaceFile(stage,target,bytes,check,createLink={_,_->denied++;throw java.nio.file.AccessDeniedException(target.toString())})
        }).use{storage->
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener(events::add).use{
                val result=storage.writeTextIfAbsent("Makefile",content)
                assertEquals("Makefile",result.path)
                assertEquals(content,storage.readTextFresh("Makefile").text)
                assertContentEquals(content.toByteArray(Charsets.UTF_8),Files.readAllBytes(temporaryDirectory.resolve("Makefile")))
                assertEquals(1,denied)
                assertEquals(listOf("Makefile"),storage.listDirectory().map{it.path})
                assertEquals(listOf(FileChangeType.CREATED),events.map{it.type})
            }
        }
    }

    @Test
    fun `exclusive fallback refuses a file that appears after staging`() {
        FileManagementSystem(temporaryDirectory,FileSystemOptions(),true,{stage,target,bytes,check->
            publishNewWorkspaceFile(stage,target,bytes,check,createLink={_,_->
                Files.writeString(target,"competing writer")
                throw java.nio.file.AccessDeniedException(target.toString())
            })
        }).use{storage->
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener(events::add).use{
                assertFailsWith<java.nio.file.FileAlreadyExistsException>{
                    storage.writeTextIfAbsent("Main.kt","must not overwrite")
                }
                assertEquals("competing writer",Files.readString(temporaryDirectory.resolve("Main.kt")))
                assertEquals(listOf("Main.kt"),storage.listDirectory().map{it.path})
                assertTrue(events.isEmpty())
            }
        }
    }

    @Test
    fun `uncertain exclusive reservation preserves full recovery stage and never emits success`() {
        FileManagementSystem(temporaryDirectory,FileSystemOptions(),true,{stage,target,bytes,check->
            publishNewWorkspaceFile(stage,target,bytes,check,createLink={_,_->throw java.nio.file.AccessDeniedException(target.toString())},
                writeReserved={channel,_->
                    channel.write(java.nio.ByteBuffer.wrap("partial".toByteArray()))
                    throw IOException("injected write failure")
                })
        }).use{storage->
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener(events::add).use{
                val error=assertFailsWith<IOException>{storage.writeTextIfAbsent("Main.kt","complete source")}
                assertTrue(error.message.orEmpty().contains("recovery stage"))
                assertEquals("partial",Files.readString(temporaryDirectory.resolve("Main.kt")))
                val stage=storage.listDirectory().single{it.name.startsWith(".astracode-")&&it.name.endsWith(".tmp")}
                assertEquals("complete source",Files.readString(temporaryDirectory.resolve(stage.path)))
                assertTrue(events.isEmpty())
                assertFailsWith<java.nio.file.FileAlreadyExistsException>{storage.writeTextIfAbsent("Main.kt","retry")}
                assertEquals("partial",Files.readString(temporaryDirectory.resolve("Main.kt")))
            }
        }
    }

    @Test
    fun `replacement during exclusive reservation survives and stage remains recoverable`() {
        FileManagementSystem(temporaryDirectory,FileSystemOptions(),true,{stage,target,bytes,check->
            publishNewWorkspaceFile(stage,target,bytes,check,createLink={_,_->throw java.nio.file.AccessDeniedException(target.toString())},
                writeReserved={channel,contents->
                    Files.move(target,target.resolveSibling("original-reservation"))
                    Files.writeString(target,"independent replacement")
                    val buffer=java.nio.ByteBuffer.wrap(contents)
                    while(buffer.hasRemaining())channel.write(buffer)
                })
        }).use{storage->
            val events=mutableListOf<FileChangeEvent>()
            storage.addChangeListener(events::add).use{
                assertFailsWith<IOException>{storage.writeTextIfAbsent("Main.kt","complete source")}
                assertEquals("independent replacement",Files.readString(temporaryDirectory.resolve("Main.kt")))
                assertEquals("complete source",Files.readString(temporaryDirectory.resolve("original-reservation")))
                val stage=storage.listDirectory().single{it.name.startsWith(".astracode-")&&it.name.endsWith(".tmp")}
                assertEquals("complete source",Files.readString(temporaryDirectory.resolve(stage.path)))
                assertTrue(events.isEmpty())
            }
        }
    }

    @Test
    fun `ambiguous link error never starts the exclusive fallback`() {
        FileManagementSystem(temporaryDirectory,FileSystemOptions(),true,{stage,target,bytes,check->
            publishNewWorkspaceFile(stage,target,bytes,check,createLink={_,_->throw IOException("ambiguous link failure")})
        }).use{storage->
            assertFailsWith<IOException>{storage.writeTextIfAbsent("Main.kt","complete source")}
            assertFalse(storage.exists("Main.kt"))
            val stage=storage.listDirectory().single{it.name.startsWith(".astracode-")&&it.name.endsWith(".tmp")}
            assertEquals("complete source",Files.readString(temporaryDirectory.resolve(stage.path)))
        }
    }

    @Test
    fun `exclusive fallback rechecks replaced workspace root before reservation`() {
        val root=Files.createDirectory(temporaryDirectory.resolve("root"))
        val retained=temporaryDirectory.resolve("retained")
        val unrelated=Files.createDirectory(temporaryDirectory.resolve("unrelated"))
        Files.writeString(unrelated.resolve("sentinel"),"independent")
        FileManagementSystem(root,FileSystemOptions(),true,{stage,target,bytes,check->
            publishNewWorkspaceFile(stage,target,bytes,check,createLink={_,_->
                Files.move(root,retained)
                Files.createSymbolicLink(root,unrelated)
                throw java.nio.file.AccessDeniedException(target.toString())
            })
        }).use{storage->
            try{
                assertFailsWith<SecurityException>{storage.writeTextIfAbsent("Main.kt","complete source")}
                assertEquals(listOf("sentinel"),Files.newDirectoryStream(unrelated).use{it.map{path->path.fileName.toString()}})
                assertEquals("independent",Files.readString(unrelated.resolve("sentinel")))
                val stage=Files.newDirectoryStream(retained).use{it.single()}
                assertEquals("complete source",Files.readString(stage))
            }finally{
                if(Files.isSymbolicLink(root))Files.delete(root)
            }
        }
    }

    @Test
    fun `enforces file size limits before returning content`() {
        val workspace = temporaryDirectory.resolve("workspace")
        Files.createDirectories(workspace)
        Files.writeString(workspace.resolve("large.txt"), "12345")
        FileManagementSystem(workspace, FileSystemOptions(maxFileBytes = 4)).use { fileSystem ->
            assertFailsWith<FileTooLargeException> { fileSystem.readText("large.txt") }
            assertFailsWith<FileTooLargeException> { fileSystem.readBytes("large.txt") }
            assertFailsWith<FileTooLargeException> { fileSystem.writeText("new.txt", "12345") }
        }
    }

    @Test
    fun `bounded bytes reject growth after metadata and preserve ordinary reads`() {
        val workspace=temporaryDirectory.resolve("bounded-inspection")
        FileManagementSystem(workspace).use{storage->
            storage.writeBytes("report.xml",byteArrayOf(1,2,3,4))
            assertContentEquals(byteArrayOf(1,2,3,4),storage.readBytesBounded("report.xml",4))
            assertFailsWith<FileTooLargeException>{storage.readBytesBounded("report.xml",3)}
            var checks=0
            assertFailsWith<FileTooLargeException>{
                storage.readBytesBounded("report.xml",4){
                    // Third callback runs inside the opened stream after the original
                    // size check/array allocation. A concurrent append must fail.
                    if(++checks==3)Files.write(workspace.resolve("report.xml"),byteArrayOf(5),java.nio.file.StandardOpenOption.APPEND)
                }
            }
            assertContentEquals(byteArrayOf(1,2,3,4,5),storage.readBytes("report.xml"))
            assertFailsWith<java.util.concurrent.CancellationException>{
                storage.readBytesBounded("report.xml",5){throw java.util.concurrent.CancellationException("Stopped")}
            }
            storage.writeBytes("empty.txt",byteArrayOf())
            assertContentEquals(byteArrayOf(),storage.readBytesBounded("empty.txt",0))
            assertFailsWith<IllegalArgumentException>{storage.readBytesBounded("empty.txt",-1)}
        }
    }

    @Test
    fun `bounded byte read never follows final or parent symlinks`() {
        val workspace=temporaryDirectory.resolve("bounded-safe")
        val outside=temporaryDirectory.resolve("outside-bounded")
        Files.createDirectories(workspace);Files.createDirectories(outside)
        val secret=Files.writeString(outside.resolve("secret.txt"),"fixture")
        try{
            Files.createSymbolicLink(workspace.resolve("escape.txt"),secret)
            Files.createSymbolicLink(workspace.resolve("escape-dir"),outside)
        }catch(_:UnsupportedOperationException){assumeTrue(false,"Symbolic links unavailable")}
        catch(_:IOException){assumeTrue(false,"Symbolic link permission unavailable")}
        FileManagementSystem(workspace).use{storage->
            assertFailsWith<SecurityException>{storage.readBytesBounded("escape.txt",100)}
            assertFailsWith<SecurityException>{storage.readBytesBounded("escape-dir/secret.txt",100)}
        }
    }

    @Test
    fun `move respects the replaceExisting setting`() {
        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            fileSystem.writeText("source.txt", "source")
            fileSystem.writeText("target.txt", "target")

            assertFailsWith<IOException> {
                fileSystem.move("source.txt", "target.txt", replaceExisting = false)
            }
            assertEquals("source", fileSystem.readText("source.txt").text)
            assertEquals("target", fileSystem.readText("target.txt").text)

            fileSystem.move("source.txt", "target.txt", replaceExisting = true)
            assertFalse(fileSystem.exists("source.txt"))
            assertEquals("source", fileSystem.readText("target.txt").text)
        }
    }

    @Test
    fun `non-recursive deletion cannot remove a non-empty directory`() {
        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            fileSystem.writeText("folder/file.txt", "data")
            assertFailsWith<DirectoryNotEmptyException> { fileSystem.delete("folder") }
            assertTrue(fileSystem.exists("folder/file.txt"))
            fileSystem.delete("folder", recursive = true)
            assertFalse(fileSystem.exists("folder"))
        }
    }

    @Test
    fun `unpaired surrogate values are persisted as replacement characters`() {
        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            val result = fileSystem.writeText("bad-surrogate.txt", "a\uD800b\uDC00c")
            assertEquals("a\uFFFD" + "b\uFFFD" + "c", result.persistedText)
            assertEquals(2, result.replacedUnpairedSurrogateCount)
            assertEquals(result.persistedText, fileSystem.readText("bad-surrogate.txt").text)
        }
    }

    @Test
    fun `binary byte operations preserve exact file contents`() {
        FileManagementSystem(temporaryDirectory.resolve("workspace")).use { fileSystem ->
            val original = byteArrayOf(0, 1, 2, 0x7f, 0x80.toByte(), 0xff.toByte(), 10, 13)
            fileSystem.writeBytes("assets/raw.bin", original)
            assertContentEquals(original, fileSystem.readBytes("assets/raw.bin"))

            val replacement = byteArrayOf(0xff.toByte(), 0, 0x42, 0x10)
            fileSystem.writeBytes("assets/raw.bin", replacement)
            assertContentEquals(replacement, fileSystem.readBytes("assets/raw.bin"))
        }
    }


}
