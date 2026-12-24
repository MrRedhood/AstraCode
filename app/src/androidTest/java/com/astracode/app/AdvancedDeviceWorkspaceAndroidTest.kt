package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class AdvancedDeviceWorkspaceAndroidTest {
    @Test fun authorizedTargetGuardsAndLogFilteringUseActualAndroidRegex(){
        assertEquals("192.168.4.2:5555",advancedAdbAddress("192.168.4.2:5555"))
        listOf("8.8.8.8:5555","010.0.0.2:5555","192.168.4.2:0","192.168.4.2:5555;id","192.168.5.500:5555").forEach{
            assertTrue(it,runCatching{advancedAdbAddress(it)}.isFailure)
        }
        val command=advancedLogCommand("192.168.4.2:5555","dev.astra.fixture")
        assertTrue(command.contains("adb -s 192.168.4.2:5555"))
        assertTrue(command.contains("--pid="))
        assertTrue(command.contains("Selected process changed"))
        assertTrue(runCatching{advancedLogCommand("device;id","dev.astra.fixture")}.isFailure)
        assertTrue(runCatching{advancedLogCommand("device","dev.astra.fixture;id")}.isFailure)
        assertTrue(localDevelopmentDocumentAuthority("com.android.externalstorage.documents"))
        assertFalse(localDevelopmentDocumentAuthority("example.remote.files"))
        assertFalse(localDevelopmentDocumentAuthority(null))
        assertTrue(safeDeviceApkEntryName("res/drawable/icon.png"))
        assertEquals("safe label",safeDeviceDisplay("safe\u202e label"))
        assertEquals("[oversized metadata label]",safeDeviceDisplay("x".repeat(4097)))
        listOf("/absolute","assets/../escape","assets//double","assets/\\back","res/\u202eunsafe","res/\nunsafe").forEach{
            assertFalse(it,safeDeviceApkEntryName(it))
        }
        val raw="""Exit 0
12-24 13:10:25.111  123  124 I Demo : ready
12-24 13:10:26.222  123  124 E Demo : error fixture
12-24 13:10:28.333  123  125 W Other : warning
Unrelated shell output"""
        assertEquals(listOf("E"),advancedLogLines(raw,"All","error fixture").map{it.level})
        assertEquals(listOf("I"),advancedLogLines(raw,"I","Demo").map{it.level})
        assertEquals(3,advancedLogLines(raw,"All","").size)
        val valid=developmentIntent("dev.astra.fixture","astra-test://sample/item/1")
        assertEquals("dev.astra.fixture",valid.`package`)
        assertEquals(android.content.Intent.ACTION_VIEW,valid.action)
        assertNull(valid.component)
        listOf("file:///tmp/test","content://private","intent://bad","https://a:b@example.org/x","javascript:alert(1)").forEach{
            assertTrue(it,runCatching{developmentIntent("dev.astra.fixture",it)}.isFailure)
        }
    }

    @Test fun deviceInspectorReadsActualAppPackageArchiveAndOwnedStorage()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val card=inspectVisibleBuild(context,context.packageName)
        assertEquals(context.packageName,card.packageName)
        assertTrue(card.targetSdk>=26)
        assertTrue(card.permissions.isNotEmpty())
        val inventory=deviceApkInventory(context,java.io.File(context.applicationInfo.sourceDir))
        assertEquals(context.packageName,inventory.card.packageName)
        assertTrue(inventory.manifestStamp.matches(Regex("[a-f0-9]{64}")))
        assertTrue(inventory.bytes>0)
        assertTrue(deviceResourceDiff(inventory,inventory).isEmpty())
        val incomplete=inventory.copy(resourceEntries=mapOf("res/a.xml" to "4:8"),complete=false)
        val other=inventory.copy(resourceEntries=mapOf("res/b.xml" to "4:8"),complete=true)
        val diff=deviceResourceDiff(incomplete,other)
        assertEquals(listOf(WorkspaceDiffRow("res/a.xml","Removed")),diff)
        val facts=currentDeviceLocalFacts(context)
        assertTrue(facts.api>=26&&facts.widthPx>0&&facts.heightPx>0&&facts.cores>0)
        val folder=Files.createTempDirectory(context.cacheDir.toPath(),"owned-metric").toFile()
        try{
            folder.resolve("a.txt").writeText("abc")
            folder.resolve("nested").mkdir()
            folder.resolve("nested/b.txt").writeText("12345")
            val totals=measureOwnedTree("Test",folder)
            assertEquals(2,totals.count)
            assertEquals(8L,totals.bytes)
            assertFalse(totals.limited)
        }finally{folder.deleteRecursively()}
    }

    @Test fun managedAdbLeasesSurviveCommandCompletionAndExactEndpointDisconnect()=runBlocking{
        var open=0
        var marker=false
        var writes=0
        val registry=ManagedAdbLeaseRegistry({
            open++
            java.io.Closeable{open--}
        },{value->marker=value;writes++})
        val first="192.168.0.8:5555";val second="192.168.0.9:5555"
        registry.ensureDaemon()
        assertEquals(1,open);assertTrue(marker)
        registry.addEndpoint(first);registry.addEndpoint(first);registry.addEndpoint(second)
        assertEquals(3,open)
        assertEquals(setOf(first,second),registry.snapshot(marker).endpoints)
        // Command failure/unknown disconnect does not call either confirmed transition.
        assertFalse(exactAdbDisconnectReceipt("Exit 0\nerror: no such device '$first'",first))
        assertFalse(exactAdbDisconnectReceipt("Exit 0\ndisconnected $second",first))
        assertTrue(exactAdbEndpointListed("Exit 0\nList of devices attached\n$first\toffline",first))
        assertFalse(exactAdbEndpointListed("Exit 0\nList of devices attached\n$second\tdevice",first))
        assertEquals(3,open)
        assertTrue(exactAdbDisconnectReceipt("Exit 0\ndisconnected $first",first))
        assertTrue(exactAdbDisconnectReceipt("Exit 0\ndisconnected from $first",first))
        registry.confirmedEndpointDisconnected(first)
        assertEquals(2,open);assertTrue(registry.snapshot(marker).daemonUnconfirmed)
        registry.confirmedEndpointDisconnected(second)
        assertEquals(1,open);assertTrue(marker)
        assertEquals(1,writes)
        var probes=0
        assertFalse(confirmManagedAdbPortClosed{++probes<2})
        assertEquals(2,probes);assertEquals(1,open)
        probes=0
        assertTrue(confirmManagedAdbPortClosed{probes++;true})
        assertEquals(3,probes)
        registry.confirmedDaemonClosed()
        assertEquals(0,open);assertFalse(marker);assertFalse(registry.snapshot(marker).daemonUnconfirmed)
        val restored=ManagedAdbLeaseRegistry({open++;java.io.Closeable{open--}},{marker=it;writes++})
        marker=true;val previousWrites=writes
        restored.restoreDaemonMarker()
        assertEquals(1,open);assertEquals(previousWrites,writes)
        assertTrue(restored.snapshot(marker).daemonUnconfirmed)
        restored.confirmedDaemonClosed()
        assertEquals(0,open);assertFalse(marker)
        val refused=ManagedAdbLeaseRegistry({error("Offline gate closed")},{error("Marker must not be written")})
        assertTrue(runCatching{refused.ensureDaemon()}.isFailure)
        assertFalse(refused.snapshot(false).activeLease)
        val shell=managedAdbLocalScript("adb devices -l")
        assertTrue(shell.contains("unset ADB_SERVER_SOCKET"))
        assertTrue(shell.contains("export ADB_SERVER_SOCKET=tcp:127.0.0.1:5037"))
    }

    @Test fun staticPreviewRendererRequiresExplicitRestartAndRejectsStaleCallbacks(){
        val preview=StaticPreviewRendererState<Any>()
        val first=Any();val replacement=Any()
        preview.attach(first)
        assertTrue(preview.lose(first));assertTrue(preview.failed)
        assertFalse(preview.lose(first))
        assertFalse(preview.restart())
        assertTrue(runCatching{preview.attach(replacement)}.isFailure)
        preview.release(first);assertTrue(preview.failed)
        assertTrue(preview.restart());assertFalse(preview.failed)
        preview.attach(replacement)
        assertFalse(preview.lose(first));assertFalse(preview.failed)
        preview.release(first)
        assertTrue(preview.lose(replacement))
        preview.release(replacement);assertTrue(preview.failed)
    }

    @Test fun localProjectRecordsRetainIndependentProfilesBoardNotebookLayoutAndTimer(){
        val context=ApplicationProvider.getApplicationContext<Context>();val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id);val other=ProjectRecords(context,UUID.randomUUID().toString())
        val profile=DeviceDevelopmentProfile.create("Phone A","dev.astra.fixture","192.168.4.2:5555","192.168.4.2:5555")
        val task=WorkspaceBoardTask.create("Check local fixtures").copy(column=WorkspaceBoardColumn.DOING)
        val cell=WorkspaceNotebookCell.create("6*7")
        val clock=WorkspaceTimeEntry.record("Source editing",1700000000000L,2000L)
        val layout=WorkspaceDashboardState.initial().move("Files",1).visible("Tasks",false)
        val data=mapOf("profile" to profile.json(),"task" to task.json(),"cell" to cell.json(),"clock" to clock.json(),"layout" to layout.json())
        try{
            records.save("advanced-fixture",data)
            val restored=ProjectRecords(context,id).read("advanced-fixture")
            assertEquals(profile,DeviceDevelopmentProfile.parse(restored.getValue("profile")))
            assertEquals(task,WorkspaceBoardTask.parse(restored.getValue("task")))
            assertEquals(cell,WorkspaceNotebookCell.parse(restored.getValue("cell")))
            assertEquals(clock,WorkspaceTimeEntry.parse(restored.getValue("clock")))
            assertEquals(layout,WorkspaceDashboardState.parse(restored.getValue("layout")))
            assertTrue(other.read("advanced-fixture").isEmpty())
            assertEquals(listOf("Tasks","Files","Recent activity","Tracked time"),layout.order)
            assertEquals(setOf("Tasks"),layout.hidden)
            val now=Instant.parse("2026-12-24T11:00:00Z").toEpochMilli()
            val days=dayBuckets(listOf(now,now-100,now-86_400_000,now+1),now,3,ZoneId.of("UTC"))
            assertEquals(listOf(0,1,2),days.map{it.second})
            val diff=workspaceDigestDiff(mapOf("same" to "A","old" to "B","changed" to "D"),mapOf("same" to "A","new" to "C","changed" to "E"))
            assertEquals(listOf("Changed","Only comparison","Only current"),diff.map{it.kind})
            assertFalse(profile.json().contains("code"))
        }finally{records.save("advanced-fixture",emptyMap())}
    }
}

class AdvancedWorkspaceEntryUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun focusedWorkspaceActionsSaveScratchpadAndCursorWithoutChangingProject(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-space-ui").toFile()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        val source="package demo\nval answer=42\n"
        root.resolve("Main.kt").writeText(source)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                var jumped:Triple<String,Int,Int>?=null
                var saveTabs=0;var restoreTabs=0
                val preferences=context.getSharedPreferences("advanced-space-ui",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.CUSTOM,setOf(Grant.READ)).save(preferences,id)
                val run=DevelopmentRun(context,id,storage,preferences,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                val access=ChatAccess("Main.kt",root.path,{error("Unexpected tool request")},{},shelf=run.shelf,
                    saveWorkspaceTabs={saveTabs++},restoreWorkspaceTabs={restoreTabs++},jumpWorkspaceCursor={path,line,col->jumped=Triple(path,line,col)})
                run.latest={access};run.editorSource={source};run.caret={source.indexOf("answer")}
                compose.setContent {AstraCodeTheme{
                    val owner=rememberCoroutineScope();val bench=remember{Bench(run,owner)}
                    Column(Modifier.verticalScroll(rememberScrollState())){bench.advancedWorkspacePage(access)}
                }}
                compose.onNodeWithTag("advanced-workspace-tab-3").performScrollTo().performClick()
                compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("advanced-scratchpad-input") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("advanced-scratchpad-input").performScrollTo().performTextInput("Independent experiment")
                compose.onNodeWithTag("advanced-scratchpad-save").performScrollTo().performClick()
                compose.waitUntil(20_000){!run.active&&run.status.startsWith("Completed")}
                assertEquals("Independent experiment",records.read("advanced-workspace-scratchpad-v1")["text"])
                compose.onNodeWithTag("advanced-workspace-tab-2").performScrollTo().performClick()
                compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("advanced-session-save-tabs") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("advanced-session-save-tabs").performScrollTo().performClick()
                compose.onNodeWithTag("advanced-session-restore-tabs").performScrollTo().performClick()
                compose.runOnIdle{assertEquals(1,saveTabs);assertEquals(1,restoreTabs)}
                compose.onNodeWithTag("advanced-session-save-caret").performScrollTo().performClick()
                compose.waitUntil(20_000){!run.active&&run.status.startsWith("Completed")}
                val receipt=records.read("advanced-workspace-caret-v1")
                assertEquals("Main.kt",receipt["path"]);assertEquals("2",receipt["line"]);assertEquals("5",receipt["column"])
                compose.onNodeWithTag("advanced-session-restore-caret").performScrollTo().performClick()
                compose.waitUntil(20_000){!run.active&&run.status.startsWith("Completed")}
                compose.runOnIdle{assertEquals(Triple("Main.kt",2,5),jumped)}
                assertEquals(source,root.resolve("Main.kt").readText())
            }
        }finally{
            records.save("advanced-workspace-scratchpad-v1",emptyMap());records.save("advanced-workspace-caret-v1",emptyMap());root.deleteRecursively()
        }
    }
}
