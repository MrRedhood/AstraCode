package com.astracode.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.nio.file.Files
import java.io.File
import com.astracode.app.storage.SafWorkspaceStorage
import com.astracode.app.storage.guardedDocumentTreeAccess
import com.astracode.filesystem.FileSystemOptions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AstraOfflineException
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.ui.theme.AstraCodeTheme
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AstraOfflineModeUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun offlineBrowserUsesInertLocalViewerAndNeverFollowsRedirect() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        AstraOfflineNetwork.setOffline(context,true)
        val listener=java.net.ServerSocket(0,1,java.net.InetAddress.getByAddress(byteArrayOf(127,0,0,1)))
        listener.soTimeout=10_000
        val received=java.util.concurrent.atomic.AtomicInteger()
        val worker=Thread{
            runCatching{listener.accept().use{socket->
                socket.soTimeout=5000
                received.incrementAndGet()
                val reader=socket.getInputStream().bufferedReader()
                while(true){val line=reader.readLine()?:break;if(line.isEmpty())break}
                socket.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: https://example.invalid/blocked\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                socket.getOutputStream().flush()
            }}
        }
        worker.start()
        try{
            compose.setContent{AstraCodeTheme{BrowserPane("http://127.0.0.1:"+listener.localPort,{})}}
            compose.waitUntil(15_000){compose.onAllNodesWithText("Local endpoint HTTP 302").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Static local text preview: no scripts, subresources or redirects.").assertExists()
            assertEquals(1,received.get())
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{
            listener.close();worker.join(2000);AstraOfflineNetwork.setOffline(context,false)
        }
    }


    @Test fun compactOfflineBrowserRejectsExternalInputThenOpensExactLoopbackWithoutRetainingFocus(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=AstraOfflineNetwork.enabled
        val baseline=AstraOfflineNetwork.activeExternalCount
        AstraOfflineNetwork.setOffline(context,true)
        val listener=java.net.ServerSocket(0,1,java.net.InetAddress.getByAddress(byteArrayOf(127,0,0,1)))
        listener.soTimeout=15000
        val received=java.util.concurrent.atomic.AtomicInteger()
        val worker=Thread{
            runCatching{listener.accept().use{socket->
                socket.soTimeout=5000
                received.incrementAndGet()
                val reader=socket.getInputStream().bufferedReader()
                while(true){val line=reader.readLine()?:break;if(line.isEmpty())break}
                val data="Local offline fixture".toByteArray()
                socket.getOutputStream().apply{
                    write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "+data.size+"\r\nConnection: close\r\n\r\n").toByteArray())
                    write(data);flush()
                }
            }}
        }
        worker.start()
        var visible by mutableStateOf(true)
        try{
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                    AstraCodeTheme{
                        if(visible)Box(Modifier.width(240.dp).height(430.dp)){BrowserPane(close={visible=false})}
                    }
                }
            }
            val input=compose.onNodeWithTag("browser-address")
            val open=compose.onNodeWithTag("offline-browser-open")
            input.performScrollTo().assertIsDisplayed().performClick()
                .performTextReplacement("https://outside.invalid/")
            input.assertIsFocused().performImeAction()
            input.performScrollTo().assertIsNotFocused()
            compose.onNodeWithTag("offline-browser-error").performScrollTo().assertIsDisplayed()
                .assertTextContains("AstraOffline blocks external navigation.",substring=true)
            assertEquals(0,received.get())
            assertEquals(baseline,AstraOfflineNetwork.activeExternalCount)
            input.performScrollTo().performClick()
                .performTextReplacement("http://127.0.0.1:${listener.localPort}/fixture")
            open.performScrollTo().assertIsDisplayed().assertIsEnabled().performTouchInput{click(center)}
            compose.waitUntil(15000){compose.onAllNodesWithText("Local offline fixture").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Static local text preview: no scripts, subresources or redirects.").assertExists()
            assertEquals(1,received.get())
            assertEquals(baseline,AstraOfflineNetwork.activeExternalCount)
            compose.onNodeWithText("Close",substring=false).performClick()
            input.performScrollTo().assertIsNotFocused()
            compose.onNodeWithTag("offline-browser-error").assertDoesNotExist()
        }finally{
            compose.runOnIdle{visible=false}
            compose.waitForIdle()
            listener.close();worker.join(2000)
            AstraOfflineNetwork.setOffline(context,prior)
        }
    }

    @Test fun compactOnlineBrowserActionsKeepAddressAndRealLocalHistoryReachable(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=AstraOfflineNetwork.enabled
        AstraOfflineNetwork.setOffline(context,false)
        val baseline=AstraOfflineNetwork.activeExternalCount
        val listener=java.net.ServerSocket(0,8,java.net.InetAddress.getByAddress(byteArrayOf(127,0,0,1)))
        val paths=java.util.Collections.synchronizedList(mutableListOf<String>())
        val worker=Thread{
            while(!listener.isClosed){
                runCatching{listener.accept().use{socket->
                    socket.soTimeout=5000
                    val reader=socket.getInputStream().bufferedReader()
                    val request=reader.readLine().orEmpty()
                    paths.add(request.substringAfter(' ',"").substringBefore(' '))
                    while(true){val line=reader.readLine()?:break;if(line.isEmpty())break}
                    val body="<html><head><title>Local browser fixture</title></head><body>Local browser fixture</body></html>".toByteArray()
                    socket.getOutputStream().apply{
                        write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "+body.size+"\r\nConnection: close\r\n\r\n").toByteArray())
                        write(body);flush()
                    }
                }}
            }
        }
        worker.start()
        val origin="http://127.0.0.1:${listener.localPort}"
        var visible by mutableStateOf(true)
        try{
            compose.setContent{
                val density=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density,2f)){
                    AstraCodeTheme{
                        if(visible)Box(Modifier.width(240.dp).height(460.dp)){
                            BrowserPane(initial=origin+"/one",close={visible=false})
                        }
                    }
                }
            }
            compose.waitUntil(15000){paths.contains("/one")&&compose.onAllNodesWithTag("browser-loading").fetchSemanticsNodes().isEmpty()}
            val browser=compose.onNodeWithTag("browser").getUnclippedBoundsInRoot()
            for(tag in listOf("browser-back","browser-close","browser-edit-address","browser-reload","browser-actions")){
                val target=compose.onNodeWithTag(tag).assertIsDisplayed().assertHasClickAction()
                val b=target.getUnclippedBoundsInRoot()
                assertTrue("Reachable browser target: "+tag,b.left>=browser.left&&b.right<=browser.right&&b.bottom<=browser.bottom)
            }
            assertEquals(baseline+1,AstraOfflineNetwork.activeExternalCount)
            val edit=compose.onNodeWithTag("browser-edit-address")
            val input=compose.onNodeWithTag("browser-address")
            edit.performTouchInput{click(center)}
            input.assertTextContains(origin+"/one")
            input.performClick().performTextReplacement(origin+"/two")
            input.performImeAction()
            compose.waitUntil(15000){paths.contains("/two")&&compose.onAllNodesWithTag("browser-loading").fetchSemanticsNodes().isEmpty()}
            input.assertDoesNotExist()
            // Forward is a real native history action, not a cosmetic menu item.
            compose.onNodeWithTag("browser-back").performTouchInput{click(center)}
            compose.onNodeWithTag("browser-actions").performTouchInput{click(center)}
            compose.waitUntil(10000){runCatching{compose.onNodeWithTag("browser-forward").assertIsEnabled()}.isSuccess}
            compose.onNodeWithTag("browser-forward").assertIsDisplayed().performTouchInput{click(center)}
            compose.onNodeWithTag("browser-actions").performTouchInput{click(center)}
            compose.waitUntil(10000){runCatching{compose.onNodeWithTag("browser-forward").assertIsNotEnabled()}.isSuccess}
            compose.onNodeWithTag("browser-developer-tools").assertIsDisplayed().performTouchInput{click(center)}
            compose.onNodeWithTag("browser-actions").performTouchInput{click(center)}
            compose.onNodeWithText("Hide developer tools").assertIsDisplayed().performClick()
            edit.performTouchInput{click(center)}
            input.assertTextContains(origin+"/two")
            compose.onNodeWithTag("browser-back").performTouchInput{click(center)}
            input.assertDoesNotExist()
            compose.onNodeWithTag("browser-actions").performTouchInput{click(center)}
            compose.onNodeWithTag("browser-home").assertIsDisplayed().performTouchInput{click(center)}
            input.assertIsDisplayed()
            compose.waitUntil(10000){AstraOfflineNetwork.activeExternalCount==baseline}
            compose.onNodeWithTag("browser-close").performTouchInput{click(center)}
            compose.runOnIdle{assertFalse(visible)}
        }finally{
            compose.runOnIdle{visible=false};compose.waitForIdle()
            listener.close();worker.join(6000)
            AstraOfflineNetwork.setOffline(context,prior)
        }
    }

    @Test fun explicitModePersistsAndBlocksManagedHttpBeforeNetwork(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        AstraOfflineNetwork.setOffline(context,false)
        try{
            compose.setContent{AstraCodeTheme{AstraOfflineSettingsPanel()}}
            compose.onNodeWithText("Enable AstraOffline").performClick()
            compose.onNodeWithText("Enable offline mode").performClick()
            compose.runOnIdle{
                assertTrue(AstraOfflineNetwork.enabled)
                assertTrue(context.getSharedPreferences(AstraOfflineNetwork.PREFERENCES,Context.MODE_PRIVATE).getBoolean(AstraOfflineNetwork.KEY,false))
            }
            val leaseError=runCatching{AstraOfflineNetwork.beginExternal()}.exceptionOrNull()
            assertTrue(leaseError is AstraOfflineException)
            // Interceptor must reject before DNS; no real request can leave.
            val error=java.util.concurrent.Executors.newSingleThreadExecutor().let{pool->
                try{pool.submit(java.util.concurrent.Callable<Throwable?>{runCatching{webClient.newCall(Request.Builder().url("https://example.invalid/").build()).execute().close()}.exceptionOrNull()}).get(5,java.util.concurrent.TimeUnit.SECONDS)}
                finally{pool.shutdownNow()}
            }
            assertTrue(error is AstraOfflineException)
            compose.onNodeWithText("Disable AstraOffline").performClick()
            compose.onNodeWithText("Disable offline mode").performClick()
            compose.runOnIdle{assertFalse(AstraOfflineNetwork.enabled)}
        }finally{AstraOfflineNetwork.setOffline(context,false)}
    }

    @Test fun localDocumentTreePublishesNewTextAndBinaryByExactIdentity(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=AstraOfflineNetwork.enabled
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"saf-new-publication").toFile()
        val local=Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAstraFixture")
        try{
            AstraOfflineNetwork.setOffline(context,true)
            SafWorkspaceStorage(context,local,FileSystemOptions()){_,_->DocumentFile.fromFile(root)}.use{storage->
                val created=storage.writeText("note.txt","offline document")
                assertEquals("note.txt",created.path)
                assertEquals("offline document",storage.readTextFresh("note.txt").text)
                val data=byteArrayOf(0,1,-1,42)
                storage.writeBytes("data.bin",data)
                assertArrayEquals(data,storage.readBytes("data.bin"))
                assertFalse(root.listFiles().orEmpty().any{it.name.startsWith(".astracode-tmp-")})
                File(root,"other.txt.txt").writeText("outside bytes")
                assertTrue(runCatching{storage.writeText("other.txt","new data")}.isFailure)
                assertEquals("outside bytes",File(root,"other.txt.txt").readText())
                assertFalse(File(root,"other.txt").exists())
            }
        }finally{
            root.deleteRecursively()
            AstraOfflineNetwork.setOffline(context,prior)
        }
    }

    @Test fun aiCreateRefusesNormalizedExistingDocumentAndPublishesOnlyExactNewName(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=AstraOfflineNetwork.enabled
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"saf-exact-ai-create").toFile()
        val local=Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAstraFixture")
        val sentinel=File(root,"README.txt").apply{writeText("existing private bytes")}
        try{
            AstraOfflineNetwork.setOffline(context,true)
            SafWorkspaceStorage(context,local,FileSystemOptions()){_,_->DocumentFile.fromFile(root)}.use{storage->
                assertFalse(storage.exists("README"))
                val preview=mutableListOf<String>()
                assertTrue(runCatching{
                    changeChatFile(storage,ToolCall(ChatTool.CREATE,"README","must not overwrite"),preview::add)
                }.exceptionOrNull() is java.nio.file.FileAlreadyExistsException)
                assertEquals("existing private bytes",sentinel.readText())
                assertEquals(setOf("README.txt"),root.listFiles().orEmpty().map{it.name}.toSet())
                assertTrue(preview.isEmpty())
                // The raw document fixture supports exact extensionless rename.
                assertEquals("Created Dockerfile",changeChatFile(storage,
                    ToolCall(ChatTool.CREATE,"Dockerfile","FROM example"),preview::add))
                assertEquals("FROM example",File(root,"Dockerfile").readText())
                assertEquals(1,preview.size)
                assertTrue(preview.single().contains("Dockerfile"))
                assertTrue(runCatching{
                    changeChatFile(storage,ToolCall(ChatTool.CREATE,"Dockerfile","replace"),preview::add)
                }.isFailure)
                assertEquals("FROM example",File(root,"Dockerfile").readText())
                assertEquals(1,preview.size)
                // Existing manual new-file normalization is intentionally unchanged.
                assertEquals("manual.txt",storage.writeText("manual","manual file").path)
                assertEquals("manual file",File(root,"manual.txt").readText())
                assertEquals(setOf("README.txt","Dockerfile","manual.txt"),root.listFiles().orEmpty().map{it.name}.toSet())
            }
        }finally{
            root.deleteRecursively()
            AstraOfflineNetwork.setOffline(context,prior)
        }
    }

    @Test fun localDocumentTreeExistingSaveRetainsRootRecoveryAndCanMoveEditedFolder(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=AstraOfflineNetwork.enabled
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"saf-existing-recovery").toFile()
        val local=Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAstraFixture")
        val nested=File(root,"nested").apply{mkdir()}
        val original=File(nested,"note.txt").apply{writeText("previous")}
        try{
            AstraOfflineNetwork.setOffline(context,true)
            SafWorkspaceStorage(context,local,FileSystemOptions()){_,_->DocumentFile.fromFile(root)}.use{storage->
                val baseline=requireNotNull(storage.readTextFresh("nested/note.txt").sourceSha256)
                original.writeText("outside")
                assertTrue(runCatching{storage.writeTextIfUnchanged("nested/note.txt","draft",baseline)}.exceptionOrNull()
                    is com.astracode.filesystem.WorkspaceTextConflictException)
                assertEquals("outside",original.readText())
                assertFalse(root.listFiles().orEmpty().any{it.name.startsWith(".astracode-backup-")})
                val current=requireNotNull(storage.readTextFresh("nested/note.txt").sourceSha256)
                val saved=storage.writeTextIfUnchanged("nested/note.txt","draft",current)
                assertEquals("nested/note.txt",saved.path)
                assertEquals("draft",original.readText())
                val recovery=root.listFiles().orEmpty().single{it.isFile&&it.name.startsWith(".astracode-backup-")}
                assertEquals("outside",recovery.readText())
                val journal=File(root,".astracode-operations/journal").listFiles().orEmpty()
                    .single{it.isFile}.readText()
                val encoded=java.util.Base64.getUrlEncoder().withoutPadding()
                assertTrue(journal.contains("operation=saf-save-backup"))
                assertTrue(journal.contains(encoded.encodeToString("nested/note.txt".toByteArray())))
                assertTrue(journal.contains(encoded.encodeToString(recovery.name.toByteArray())))
                assertFalse(nested.listFiles().orEmpty().any{it.name.startsWith(".astracode-")})
                storage.writeTextIfUnchanged("nested/note.txt","draft",requireNotNull(saved.persistedSha256))
                assertEquals(1,root.listFiles().orEmpty().count{it.name.startsWith(".astracode-backup-")})
                storage.createDirectory("destination")
                assertEquals("destination/nested",storage.move("nested","destination/nested").path)
                assertEquals("draft",storage.readTextFresh("destination/nested/note.txt").text)
                assertFalse(nested.exists())
                assertEquals("outside",recovery.readText())
                val binary=File(root,"raw.bin").apply{writeBytes(byteArrayOf(0,-1,5))}
                storage.writeBytes("raw.bin",byteArrayOf(7,8))
                assertArrayEquals(byteArrayOf(7,8),binary.readBytes())
                assertTrue(root.listFiles().orEmpty().filter{it.name.startsWith(".astracode-backup-")}
                    .any{it.readBytes().contentEquals(byteArrayOf(0,-1,5))})
            }
        }finally{
            root.deleteRecursively()
            AstraOfflineNetwork.setOffline(context,prior)
        }
    }

    @Test fun externalFileRecoveryInspectsActualRetainedCopiesWithoutChangingAnyFile(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=AstraOfflineNetwork.enabled
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"saf-recovery-inventory").toFile()
        val local=Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAstraFixture")
        val original=File(root,"note.txt").apply{writeText("earlier")}
        val nested=File(root,"nested").apply{mkdir()}
        val nestedCopy=File(nested,".astracode-backup-aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa.txt").apply{writeText("older")}
        try{
            AstraOfflineNetwork.setOffline(context,true)
            SafWorkspaceStorage(context,local,FileSystemOptions()){_,_->DocumentFile.fromFile(root)}.use{storage->
                storage.writeText("note.txt","current")
                val retained=root.listFiles().orEmpty().single{it.name.startsWith(".astracode-backup-")}
                assertEquals("earlier",retained.readText())
                val before=root.walkTopDown().filter{it.isFile}.associate{it.relativeTo(root).path to it.readBytes().toList()}
                compose.setContent{AstraCodeTheme{WorkspaceSafetyDialog(storage,"",true,{},{},{})}}
                compose.onNodeWithTag("workspace-backup-summary").assertDoesNotExist()
                compose.onNodeWithTag("workspace-backup-scan").performScrollTo().performClick()
                compose.waitUntil(10_000){
                    compose.onAllNodesWithTag("workspace-backup-summary").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("workspace-backup-summary").assertTextContains("2 backup-named files · 12 bytes reported")
                compose.onNodeWithTag("workspace-backup-path-0").assertTextContains(retained.name)
                compose.onNodeWithTag("workspace-backup-path-1").assertTextContains("nested/"+nestedCopy.name)
                compose.onNodeWithTag("workspace-backup-partial").assertDoesNotExist()
                assertEquals(before,root.walkTopDown().filter{it.isFile}.associate{it.relativeTo(root).path to it.readBytes().toList()})
                assertEquals("current",original.readText())
                // Explicit user-like external removal followed by Refresh must
                // re-observe metadata rather than presenting a stale receipt.
                assertTrue(nestedCopy.delete())
                compose.onNodeWithTag("workspace-backup-scan").performScrollTo().performClick()
                compose.waitUntil(10_000){
                    compose.onAllNodesWithText("1 backup-named files · 7 bytes reported").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("workspace-backup-path-1").assertDoesNotExist()
                assertEquals("earlier",retained.readText())
                assertEquals("current",original.readText())
                compose.onNodeWithTag("workspace-safety-close").performClick()
            }
        }finally{
            root.deleteRecursively()
            AstraOfflineNetwork.setOffline(context,prior)
        }
    }

    @Test fun managedSafTreeOperationsGuardTheProviderBeforeMetadataReadOrMutation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val network=AstraOfflineNetwork
        val prior=network.enabled
        val unknown=Uri.parse("content://example.remote.documents/tree/root")
        val local=Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AAstraFixture")
        var factoryCalls=0
        val baseline=network.activeExternalCount
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"saf-offline-fixture").toFile()
        val file=File(root,"x.txt").apply{writeText("original")}
        fun open(uri:Uri,external:Boolean)=SafWorkspaceStorage(context,uri,FileSystemOptions()){_,_->
            factoryCalls++
            if(external)assertTrue(network.activeExternalCount>baseline)
            else assertEquals(baseline,network.activeExternalCount)
            // Real DocumentFile operations over a local private fixture. The
            // URI controls policy only, so no test contacts a remote provider.
            DocumentFile.fromFile(root)
        }
        try{
            network.setOffline(context,true)
            assertTrue(runCatching{open(unknown,true)}.exceptionOrNull() is AstraOfflineException)
            assertEquals(0,factoryCalls)
            assertTrue(runCatching{guardedDocumentTreeAccess(unknown){error("must not query remote bookmark")}}.exceptionOrNull() is AstraOfflineException)
            open(local,false).use{storage->
                assertEquals(root.name,storage.displayName)
                assertEquals("folder",storage.createDirectory("folder").path)
                assertTrue(storage.exists("folder"))
                assertTrue(storage.listDirectory("").any{it.name=="folder"})
                assertEquals("renamed",storage.move("folder","renamed").path)
                storage.delete("renamed")
                assertEquals(listOf("x.txt"),storage.scanTree(4).map{it.path})
                assertEquals("original",storage.readText("x.txt").text)
            }
            assertEquals(baseline,network.activeExternalCount)
            network.setOffline(context,false)
            assertEquals("reviewed metadata",guardedDocumentTreeAccess(unknown){
                assertEquals(baseline+1,network.activeExternalCount)
                "reviewed metadata"
            })
            assertTrue(runCatching{guardedDocumentTreeAccess(unknown){error("provider fixture failure")}}.isFailure)
            assertEquals(baseline,network.activeExternalCount)
            open(unknown,true).use{storage->
                assertEquals(baseline,network.activeExternalCount)
                var observed=false
                storage.addChangeListener{
                    observed=true
                    assertTrue("The mutation must still hold its external lease",network.activeExternalCount>baseline)
                    assertTrue("Offline switch must be blocked while the provider operation is active",
                        runCatching{network.setOffline(context,true)}.isFailure)
                }.use{
                    assertEquals("folder",storage.createDirectory("folder").path)
                    assertTrue(observed)
                }
                assertFalse(network.enabled)
                assertTrue(storage.exists("folder"))
                assertTrue(storage.scanTree(4).any{it.name=="folder"})
                assertEquals("original",storage.readText("x.txt").text)
                assertEquals(baseline,network.activeExternalCount)
                network.setOffline(context,true)
                // Cached label remains usable on Home while all provider-facing
                // calls fail before even their first DocumentFile query.
                assertEquals(root.name,storage.displayName)
                val operations:List<()->Any?> = listOf(
                    {storage.exists("folder")},{storage.listDirectory("")},
                    {storage.createDirectory("other")},{storage.readText("x.txt")},
                    {storage.readTextFresh("x.txt")},{storage.readBytes("x.txt")},
                    {storage.writeText("x.txt","new")},{storage.writeTextIfUnchanged("x.txt","new","a".repeat(64))},
                    {storage.writeBytes("x.txt",byteArrayOf(1))},{storage.move("folder","other")},
                    {storage.delete("folder",true)},{storage.scanTree(4)},{storage.listRecoveryCopies()}
                )
                operations.forEach{action->
                    assertTrue(runCatching{action()}.exceptionOrNull() is AstraOfflineException)
                    assertTrue(File(root,"folder").isDirectory)
                    assertFalse(File(root,"other").exists())
                    assertEquals("original",file.readText())
                }
                assertEquals(baseline,network.activeExternalCount)
                network.setOffline(context,false)
                storage.delete("folder")
                assertEquals(listOf("x.txt"),storage.listDirectory("").map{it.path})
            }
            assertEquals(baseline,network.activeExternalCount)
        }finally{
            root.deleteRecursively()
            network.setOffline(context,prior)
        }
    }
}
