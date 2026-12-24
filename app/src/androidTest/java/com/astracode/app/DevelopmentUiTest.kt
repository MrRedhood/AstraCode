package com.astracode.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class DevelopmentUiTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun staleForegroundOwnerCannotFinishNewerDevelopmentTask() {
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        assertTrue(DevelopmentService.begin(first) {})
        try {
            assertFalse(DevelopmentService.begin(second) {})
            DevelopmentService.finish(first)
            assertTrue(DevelopmentService.begin(second) {})
            DevelopmentService.finish(first)
            assertNotNull(DevelopmentService.stopRun)
        } finally {
            DevelopmentService.finish(first)
            DevelopmentService.finish(second)
        }
        assertNull(DevelopmentService.stopRun)
    }

    @Test fun workflowSkipsBlockedChildrenAndKeepsIndependentChecks() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"workflow").toFile()
        try {
            val id = UUID.randomUUID().toString()
            val prefs = context.getSharedPreferences("bench-test",Context.MODE_PRIVATE)
            ChatPermissions(AccessLevel.FULL).save(prefs,id)
            FileManagementSystem(root.toPath()).use { storage ->
                val session = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                val actions = mutableListOf<String>()
                session.latest = {
                    ChatAccess(null,root.path,{ error("unexpected tool") },{},shelf=session.shelf,command={ script,_ ->
                        actions.add(script)
                        if (script=="false") "Exit 1\n" else "Exit 0\n"
                    })
                }
                runBlocking {
                    session.load()
                    session.configureBench(mapOf("profile" to DevProfile.WEB.name))
                    val result = session.executeFlow(listOf(
                        FlowNode("Terminal","false",emptySet(),false),
                        FlowNode("Terminal","blocked",setOf(1),false),
                        FlowNode("Terminal","independent",emptySet(),false),
                        FlowNode("Terminal","success-without-marker",emptySet(),false,expectedOutput = "must print marker"),
                        FlowNode("Terminal","after-unmet-acceptance",setOf(4),false)))
                    assertTrue("Skipped" in result)
                    assertTrue("Acceptance phrase missing" in result)
                    assertEquals(listOf("false","independent","success-without-marker"),actions)
                    assertEquals(listOf(DashboardPhase.Failed, DashboardPhase.Blocked, DashboardPhase.Passed,
                        DashboardPhase.Failed, DashboardPhase.Blocked), session.agentLedger.workflow.map { it.phase })
                    session.persist(false)
                    val loaded = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                    loaded.load()
                    assertEquals(GoalTarget.NODE,loaded.missionSpec.target)
                    assertTrue(loaded.timeline.any { "Passed" in it })
                    val generated=loaded.backend("backend")
                    loaded.makeFiles(generated)
                    assertEquals(generated.getValue("backend/server.py"),storage.readText("backend/server.py").text)
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun autonomousRepairChecksRealExitCodesAndCanRevert() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"repair").toFile()
        val id = UUID.randomUUID().toString()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val prefs = context.getSharedPreferences("development-test",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs,id)
                val run = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                val shell = TermuxShell.get(context).runner(root)
                val calls = mutableListOf<String>()
                run.latest = {
                    ChatAccess(null,root.path,{ error("unexpected tool") },{},command = { script,_ ->
                        calls += script
                        val r = shell.execute(script)
                        "Exit " + r.exitCode + "\n" + r.standardOutput + r.standardError
                    })
                }
                runBlocking {
                    run.load()
                    run.goal = "Write and verify example"
                    run.build = "grep -q fixed Demo.kt || { echo broken; exit 1; }"
                    run.tests = "test -f Check.kt"
                    run.retries = 1
                    run.lowPower = false
                    var plans = 0
                    var workers = 0
                    var peak = 0
                    run.develop { prompt ->
                        when {
                            prompt.startsWith("Plan this") -> {
                                if (++plans == 2) assertTrue("broken" in prompt)
                                """{"summary":"repair","tasks":[{"task":"implement","files":["Demo.kt"]},{"task":"verify","files":["Check.kt"]}]}"""
                            }
                            prompt.startsWith("Implement only") -> {
                                workers++
                                peak = maxOf(peak,workers)
                                delay(50)
                                workers--
                                if ("\nAssigned\nTemporary role · Developer\nverify" in prompt) """{"files":{"Check.kt":"// test"}}"""
                                else if (plans == 1) """{"files":{"Demo.kt":"// broken"}}"""
                                else """{"files":{"Demo.kt":"// fixed"}}"""
                            }
                            prompt.startsWith("Review the actual") -> {
                                assertTrue(prompt.contains("Complete eligible text diff · 2 files"))
                                assertTrue(prompt.contains("File \"Demo.kt\" · created"))
                                assertTrue(prompt.contains("File \"Check.kt\" · created"))
                                assertTrue(prompt.contains(JSONObject.quote("// fixed")))
                                assertTrue(prompt.contains("Configured build and test commands returned successful exit statuses"))
                                """{"passed":true,"evidence":"Verified project"}"""
                            }
                            else -> error("Unexpected request")
                        }
                    }
                    assertEquals(2,peak)
                    assertEquals(listOf(run.build,run.build,run.tests),calls)
                    assertEquals("// fixed",storage.readText("Demo.kt").text)
                    assertTrue(run.notes.contains("Verified project"))
                    assertEquals(2,run.changes.size)
                    run.applyBatch(run.changes.map { it.reverse() },false)
                    assertFalse(storage.exists("Demo.kt"))
                    assertTrue(run.changes.isEmpty())
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun completeReviewGateWithholdsIncompleteAndDriftedSourceBeforeReviewerRequests()=runBlocking{
        for(oversized in listOf(true,false)){
            val root=Files.createTempDirectory(context.cacheDir.toPath(),"review-coverage").toFile()
            val id=UUID.randomUUID().toString()
            val prefs=context.getSharedPreferences("review-coverage-"+id,Context.MODE_PRIVATE)
            try{
                FileManagementSystem(root.toPath()).use{storage->
                    ChatPermissions(AccessLevel.FULL).save(prefs,id)
                    val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                    val commands=mutableListOf<String>()
                    run.latest={ChatAccess(null,root.path,{error("unexpected tool")},{},command={script,_->
                        commands+=script
                        if(!oversized&&script=="fixture-test")storage.writeText("Demo.kt","// unexpected local source drift")
                        "Exit 0\n"
                    })}
                    run.load();run.goal="Implement a checked feature";run.build="fixture-build";run.tests="fixture-test"
                    run.lowPower=false;run.retries=0;run.rollbackOnFailure=false
                    val proposed=if(oversized)"val data = \""+("x".repeat(15_001))+"\"" else "// reviewed change"
                    var reviewerCalls=0
                    val result=runCatching{
                        run.develop{prompt->
                            when{
                                prompt.startsWith("Plan this")->"""{"summary":"fixture","tasks":[{"task":"implement","files":["Demo.kt"]}]}"""
                                prompt.startsWith("Implement only")->JSONObject().put("files",JSONObject().put("Demo.kt",proposed)).toString()
                                prompt.startsWith("Review the actual")->{reviewerCalls++;"""{"passed":true,"evidence":"Unexpected pass"}"""}
                                else->error("Unexpected request")
                            }
                        }
                    }
                    assertTrue(result.isFailure)
                    assertEquals(0,reviewerCalls)
                    assertEquals(if(oversized)emptyList<String>() else listOf(run.build,run.tests),commands)
                    val message=result.exceptionOrNull()?.message.orEmpty()
                    assertTrue(message,if(oversized)message.contains("Automatic review") else message.contains("Sources changed during configured checks"))
                    assertEquals(!oversized,storage.exists("Demo.kt"))
                    assertFalse(run.notes.contains("Unexpected pass"))
                }
            }finally{prefs.edit().clear().commit();root.deleteRecursively()}
        }
    }

    @Test fun durableAuthorReservationSurvivesRestartBeforeMissionCheckpointAndFreshMissionIsIsolated()=runBlocking{
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"mission-author-proof").toFile()
        val id=UUID.randomUUID().toString()
        val prefs=context.getSharedPreferences("author-proof-"+id,Context.MODE_PRIVATE)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                fun session()=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                val first=session();first.load()
                val primary=reviewerRouteKey(first.route.id,first.route.model)
                val actual=reviewerRouteKey("fixture-alternate-provider","actual-author-model")
                val initial=prepareMissionAuthorProof(null,primary)
                val checkpoint=MissionState(MissionSpec(GoalTarget.CUSTOM,consensusReview=true),
                    "goal","identity",phase=MissionPhase.IMPLEMENT,authorRoutes=initial.routes,authorProvenanceId=initial.id)
                first.records.save(missionAuthorProvenanceSlot(initial.id),initial.encode())
                first.records.save("mission",checkpoint.snapshot())
                first.mission=checkpoint
                first.missionAuthorRoutes+=initial.routes
                first.reserveDurableMissionAuthor(actual)
                // No progress checkpoint after the reservation: exactly the hard
                // restart window that used to lose an actual author route.
                assertEquals(setOf(primary),MissionState.restore(first.records.read("mission"))!!.authorRoutes)
                val second=session();second.load()
                val restored=second.prepareDurableMissionAuthors(second.mission)
                assertEquals(setOf(primary,actual),restored.routes)
                assertEquals(restored.routes,second.readDurableMissionAuthors())
                val fresh=second.prepareDurableMissionAuthors(null)
                assertNotEquals(initial.id,fresh.id)
                assertEquals(setOf(primary),fresh.routes)
                second.records.save(missionAuthorProvenanceSlot(fresh.id),fresh.encode())
                assertEquals(restored.routes,MissionAuthorProvenance.decode(second.records.read(missionAuthorProvenanceSlot(initial.id))).routes)
                // Even a valid old checkpoint cannot claim independence after
                // its encrypted reservation evidence is unavailable.
                second.records.save(missionAuthorProvenanceSlot(initial.id),emptyMap())
                assertTrue(runCatching{second.prepareDurableMissionAuthors(second.mission)}.isFailure)
                second.records.save(missionAuthorProvenanceSlot(fresh.id),emptyMap())
                second.records.save("mission",emptyMap())
            }
        }finally{prefs.edit().clear().commit();root.deleteRecursively()}
    }

    @Test fun durableGlobalMissionBudgetRestoresReservationsBeforeCheckpointAndRejectsRollback()=runBlocking{
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"mission-usage-proof").toFile()
        val workspace=UUID.randomUUID().toString()
        val prefs=context.getSharedPreferences("usage-proof-"+workspace,Context.MODE_PRIVATE)
        val id="a".repeat(32)
        val other="b".repeat(32)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                fun session()=DevelopmentRun(context,workspace,storage,prefs,ExtensionShelf(context,workspace),Mutex())
                val first=session();first.load()
                val saved=MissionState(MissionSpec(GoalTarget.CUSTOM,resume=true),"goal","identity",
                    phase=MissionPhase.IMPLEMENT,authorProvenanceId=id,usageJournalRequired=true)
                first.prepareMissionUsage(null,id)
                first.mission=saved
                first.records.save("mission",saved.snapshot())
                val done=first.reserveMissionModelBudget("abcd",8,24)
                first.settleMissionModelBudget(done,"12345678")
                val pending=first.reserveMissionModelBudget("界",7,24)
                first.reserveMissionCommandBudget()
                assertEquals(2,pending)
                assertEquals(4L,first.budget.estimatedTokens)
                // The old mission checkpoint still has zero calls: process loss
                // during the second request must not recover those allowances.
                assertEquals(0,MissionState.restore(first.records.read("mission"))!!.calls)
                val second=session();second.load()
                second.prepareMissionUsage(second.mission,id)
                assertEquals(2,second.calls);assertEquals(1,second.budget.commands)
                assertEquals(11L,second.budget.estimatedTokens)
                val ticket=second.reserveMissionModelBudget("abcd",7,24)
                second.settleMissionModelBudget(ticket,"x")
                assertEquals(3,second.calls);assertEquals(13L,second.budget.estimatedTokens)
                val slot=missionUsageSlot(id)
                val receipt=MissionUsageJournal.decode(second.records.read(slot))
                assertEquals(13L,receipt.tokens);assertTrue(receipt.pending.isEmpty())
                second.records.save(slot,MissionUsageJournal(id).encode())
                assertTrue(runCatching{second.reserveMissionCommandBudget()}.isFailure)
                second.records.save(slot,receipt.encode())
                val third=session();third.load()
                third.prepareMissionUsage(third.mission,id)
                assertEquals(13L,third.budget.estimatedTokens)
                third.prepareMissionUsage(null,other)
                third.mission=saved.copy(authorProvenanceId=other)
                assertEquals(0,third.calls);assertEquals(0,third.budget.commands);assertEquals(0L,third.budget.estimatedTokens)
                assertEquals(receipt,MissionUsageJournal.decode(third.records.read(slot)))
                third.records.save(missionUsageSlot(other),emptyMap())
                assertTrue(runCatching{third.prepareMissionUsage(third.mission,other)}.isFailure)
                third.records.save(slot,emptyMap());third.records.save("mission",emptyMap())
            }
        }finally{prefs.edit().clear().commit();root.deleteRecursively()}
    }

    @Test fun reviewSnapshotDoesNotMistakeIneligibleExistingSourceForDeletion()=runBlocking{
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"review-eligibility").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val source=File(root,"Source.kt")
                source.writeText("val original = 1")
                val old=mapOf("@time" to "1")+projectSources(storage)
                assertEquals("val original = 1",old["Source.kt"])
                val token="sk-"+"A".repeat(30)
                for(bytes in listOf(ByteArray(524_289){'x'.code.toByte()},
                    "val token = \"$token\"".toByteArray(),
                    byteArrayOf(0xef.toByte(),0xbb.toByte(),0xbf.toByte())+"val original = 2".toByteArray(),
                    byteArrayOf(0xff.toByte(),0xfe.toByte(),0x61))){
                    source.writeBytes(bytes)
                    assertFalse(projectSources(storage).containsKey("Source.kt"))
                    val blocked=runCatching{checkedReviewSources(storage,old)}.exceptionOrNull()
                    assertNotNull(blocked)
                    assertTrue(blocked!!.message.orEmpty().contains("still present"))
                    assertFalse(blocked.message.orEmpty().contains(token))
                }
                assertTrue(source.delete())
                val snapshot=checkedReviewSources(storage,old)
                val packet=buildReviewSnapshot(old,snapshot).packet
                assertEquals(listOf("Source.kt"),packet.files.map{it.path})
                assertNull(packet.files.single().afterSha)
                assertTrue(packet.wire.contains("deleted"))
                // A dangling link is an existing path, not evidence of absence.
                Files.createSymbolicLink(source.toPath(),root.toPath().resolve("missing-target.kt"))
                try{
                    assertTrue(runCatching{confirmedReviewPathAbsent(storage,"Source.kt")}.isFailure)
                    assertTrue(runCatching{checkedReviewSources(storage,old)}.isFailure)
                }finally{Files.delete(source.toPath())}
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun missionReviewerChecklistUsesOneReviewPersistsReceiptsAndPausesIncompleteEvidence()=runBlocking{
        for(mode in listOf("accepted","malformed","drift")){
            val valid=mode=="accepted"
            val malformed=mode=="malformed"
            val root=Files.createTempDirectory(context.cacheDir.toPath(),"criterion-review").toFile()
            val id=UUID.randomUUID().toString()
            val prefs=context.getSharedPreferences("criterion-review-"+id,Context.MODE_PRIVATE)
            try{
                FileManagementSystem(root.toPath()).use{storage->
                    ChatPermissions(AccessLevel.FULL).save(prefs,id)
                    val shell=TermuxShell.get(context).runner(root)
                    val commands=mutableListOf<String>()
                    fun session()=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{
                        latest={ChatAccess(null,root.path,{error("unexpected tool")},{},command={script,_->
                            commands+=script
                            val actual=shell.execute(script)
                            "Exit "+actual.exitCode+"\n"+actual.standardOutput+actual.standardError
                        })}
                    }
                    val run=session();run.load();run.goal="Add the marker implementation"
                    run.build="grep -q expected Demo.kt";run.tests="grep -q expected Demo.kt"
                    run.lowPower=false;run.retries=1;run.rollbackOnFailure=false
                    val firstCriterion="Implementation includes the expected marker"
                    run.missionSpec=MissionSpec(GoalTarget.CUSTOM,
                        criteria=firstCriterion+"\n@build\nConfigured test command exits successfully")
                    var plans=0;var reviewerCalls=0
                    val result=runCatching{
                        run.startMission{prompt->
                            when{
                                prompt.startsWith("Plan this")->{plans++;"""{"summary":"marker","tasks":[{"task":"implement","files":["Demo.kt"]}]}"""}
                                prompt.startsWith("Implement only")->"""{"files":{"Demo.kt":"// expected"}}"""
                                prompt.startsWith("Review the actual")->{
                                    reviewerCalls++
                                    val exact="C1 "+JSONObject.quote(firstCriterion)
                                    assertTrue(prompt.contains(exact))
                                    assertEquals(prompt.indexOf(exact),prompt.lastIndexOf(exact))
                                    assertTrue(prompt.contains("C3 "))
                                    assertTrue(prompt.contains("S1 "))
                                    assertTrue(prompt.contains("R2 "))
                                    if(mode=="drift")storage.writeText("Demo.kt","// changed during reviewer response")
                                    if(!malformed)"""{"passed":true,"evidence":"Configured evidence reviewed.","criteria":[{"id":"C1","status":"SUPPORTED","refs":["S1","BUILD"],"evidence":"Saved marker and build check support the requirement."},{"id":"C3","status":"SUPPORTED","refs":["TEST"],"evidence":"Configured test exited 0; count not implied."}]}"""
                                    else """{"passed":true,"evidence":"Incomplete generic reviewer claim.","criteria":[{"id":"C1","status":"SUPPORTED","refs":["S1"],"evidence":"Marker present."}]}"""
                                }
                                else->error("Unexpected request")
                            }
                        }
                    }
                    assertEquals(valid,result.isSuccess)
                    assertEquals(1,plans);assertEquals(1,reviewerCalls)
                    assertEquals(listOf(run.build,run.tests),commands)
                    val saved=requireNotNull(run.mission)
                    assertEquals(2,saved.commands)
                    val usageRecord=MissionUsageJournal.decode(run.records.read(missionUsageSlot(saved.authorProvenanceId)))
                    assertEquals(2,usageRecord.commands)
                    assertEquals(0,usageRecord.calls) // fake model replies never dispatch an API request
                    assertEquals(listOf("C1","C3"),saved.reviewChecklist!!.criteria.map{it.id})
                    assertEquals(if(malformed)ConsensusVerdict.INVALID else ConsensusVerdict.ACCEPTED,saved.singleChecklistReview!!.verdict)
                    assertEquals(mode=="drift",saved.reviewChecklistInvalidated)
                    if(mode=="drift")assertTrue(missionChecklistSupportedIds(saved).isEmpty())
                    assertEquals(valid,missionCompletionVerified(saved))
                    val restored=session();restored.load()
                    assertEquals(saved.reviewChecklist,restored.mission!!.reviewChecklist)
                    assertEquals(saved.singleChecklistReview,restored.mission!!.singleChecklistReview)
                    assertEquals(saved.reviewChecklistInvalidated,restored.mission!!.reviewChecklistInvalidated)
                    assertEquals(valid,missionCompletionVerified(restored.mission!!))
                    restored.records.save(missionAuthorProvenanceSlot(saved.authorProvenanceId),emptyMap())
                    restored.records.save(missionUsageSlot(saved.authorProvenanceId),emptyMap())
                    restored.records.save("mission",emptyMap())
                }
            }finally{prefs.edit().clear().commit();root.deleteRecursively()}
        }
    }

    @Test fun missionResumesAtDependentWorkerAfterInterruption() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"resume").toFile()
        val id = UUID.randomUUID().toString()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val prefs = context.getSharedPreferences("mission-test",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs,id)
                val shell = TermuxShell.get(context).runner(root)
                val commands = mutableListOf<String>()
                fun session() = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply {
                    latest = {
                        ChatAccess(null,root.path,{ error("unexpected tool") },{},command = { script,_ ->
                            commands += script
                            val result = shell.execute(script)
                            "Exit " + result.exitCode + "\n" + result.standardOutput + result.standardError
                        })
                    }
                }
                runBlocking {
                    val first = session()
                    first.load()
                    first.goal = "Add a demo and a check"
                    first.lowPower = false
                    first.build = "grep -q ready Demo.kt"
                    first.tests = "test -f Check.kt"
                    first.missionSpec = MissionSpec(GoalTarget.CUSTOM,resume = true)
                    val interrupted = runCatching {
                        first.startMission { prompt ->
                            when {
                                prompt.startsWith("Plan this") ->
                                    """{"summary":"demo","tasks":[{"task":"implement","files":["Demo.kt"]},{"task":"verify","files":["Check.kt"],"after":[1]}]}"""
                                "\nAssigned\nTemporary role · Developer\nimplement" in prompt -> """{"files":{"Demo.kt":"// ready"}}"""
                                else -> throw CancellationException("Simulated interruption")
                            }
                        }
                    }
                    assertTrue(interrupted.exceptionOrNull() is CancellationException)
                    assertFalse(storage.exists("Demo.kt"))
                    assertTrue(commands.isEmpty())
                    val second = session()
                    second.load()
                    assertEquals(first.goal,second.goal)
                    assertTrue(second.mission!!.canResumeAutomatically)
                    assertEquals(1,second.mission!!.wave)
                    second.startMission(true) { prompt ->
                        when {
                            "\nAssigned\nTemporary role · Developer\nverify" in prompt -> {
                                assertTrue("ready" in prompt)
                                """{"files":{"Check.kt":"// tested"}}"""
                            }
                            prompt.startsWith("Review the actual") -> """{"passed":true,"evidence":"Both files were checked"}"""
                            else -> error("Unexpected replay: " + prompt.take(80))
                        }
                    }
                    assertEquals(listOf(first.build,first.tests),commands)
                    assertEquals("// ready",storage.readText("Demo.kt").text)
                    assertEquals(MissionPhase.DONE,second.mission!!.phase)
                    assertFalse(second.mission!!.running)
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun missionKeepsAValidatedSiblingWithinAnInterruptedParallelWave() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"resume-parallel").toFile()
        val id = UUID.randomUUID().toString()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val prefs = context.getSharedPreferences("mission-test",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs,id)
                val shell = TermuxShell.get(context).runner(root)
                val commands = mutableListOf<String>()
                fun session() = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply {
                    latest = { ChatAccess(null,root.path,{ error("unexpected tool") },{},command = { script,_ ->
                        commands += script
                        val result = shell.execute(script)
                        "Exit " + result.exitCode + "\n" + result.standardOutput + result.standardError
                    }) }
                }
                runBlocking {
                    val first = session()
                    first.load()
                    first.parallel = 2
                    first.goal = "Add a demo and check"
                    first.lowPower = false
                    first.build = "grep -q ready Demo.kt"
                    first.tests = "test -f Check.kt"
                    first.missionSpec = MissionSpec(GoalTarget.CUSTOM,resume = true)
                    val interrupted = runCatching {
                        first.startMission { prompt ->
                            when {
                                prompt.startsWith("Plan this") -> """{"summary":"demo","tasks":[{"task":"implement","files":["Demo.kt"]},{"task":"verify","files":["Check.kt"]}]}"""
                                "\nAssigned\nTemporary role · Developer\nimplement" in prompt -> """{"files":{"Demo.kt":"// ready"}}"""
                                "\nAssigned\nTemporary role · Developer\nverify" in prompt -> {
                                    kotlinx.coroutines.withTimeout(5_000) {
                                        while (first.mission?.validatedWorkers != setOf(0)) kotlinx.coroutines.delay(10)
                                    }
                                    throw CancellationException("Interrupted after sibling validation")
                                }
                                else -> error("Unexpected command before the whole wave completes")
                            }
                        }
                    }
                    assertTrue(interrupted.exceptionOrNull() is CancellationException)
                    assertFalse(storage.exists("Demo.kt"))
                    assertTrue(commands.isEmpty())
                    val second = session()
                    second.load()
                    assertEquals(0,second.mission!!.wave)
                    assertEquals(setOf(0),second.mission!!.validatedWorkers)
                    second.startMission(true) { prompt ->
                        when {
                            "\nAssigned\nTemporary role · Developer\nverify" in prompt -> """{"files":{"Check.kt":"// tested"}}"""
                            prompt.startsWith("Review the actual") -> """{"passed":true,"evidence":"Both files were checked"}"""
                            else -> error("Replayed completed worker or plan: " + prompt.take(80))
                        }
                    }
                    assertEquals(listOf(first.build,first.tests),commands)
                    assertEquals("// ready",storage.readText("Demo.kt").text)
                    assertEquals(MissionPhase.DONE,second.mission!!.phase)
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun missionSupervisorFailureRetainsIndependentWorkerAndResumesOnlyMissingDependency() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"supervised-resume").toFile()
        val id = UUID.randomUUID().toString()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val prefs=context.getSharedPreferences("mission-test",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs,id)
                val shell=TermuxShell.get(context).runner(root)
                val commands=mutableListOf<String>()
                fun session()=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{
                    latest={ChatAccess(null,root.path,{error("unexpected tool")},{},command={script,_->
                        commands+=script
                        val result=shell.execute(script)
                        "Exit "+result.exitCode+"\n"+result.standardOutput+result.standardError
                    })}
                }
                runBlocking{
                    val first=session()
                    first.load()
                    first.parallel=2
                    first.goal="Create implementation, independent metadata and dependent verification"
                    first.lowPower=false
                    first.build="grep -q ready Main.kt && grep -q metadata Meta.kt"
                    first.tests="grep -q regression Check.kt"
                    first.missionSpec=MissionSpec(GoalTarget.CUSTOM,resume=true)
                    val failed=runCatching{
                        first.startMission { prompt->
                            when{
                                prompt.startsWith("Plan this")->"""{"summary":"bounded goal","tasks":[{"task":"implement","files":["Main.kt"]},{"task":"metadata","files":["Meta.kt"]},{"task":"regression","files":["Check.kt"],"after":[1,2]}]}"""
                                "\nAssigned\n" in prompt && "\nimplement\n" in prompt->throw IllegalStateException("Temporary worker validation failure")
                                "\nAssigned\n" in prompt && "\nmetadata\n" in prompt->"""{"files":{"Meta.kt":"// metadata"}}"""
                                else->error("Dependent action ran before prerequisites: "+prompt.take(80))
                            }
                        }
                    }
                    assertTrue(failed.isFailure)
                    assertEquals(setOf(1),first.mission!!.validatedWorkers)
                    assertFalse(storage.exists("Main.kt"))
                    assertFalse(storage.exists("Meta.kt"))
                    assertFalse(storage.exists("Check.kt"))
                    assertTrue(commands.isEmpty())
                    val second=session()
                    second.load()
                    assertEquals(setOf(1),second.mission!!.validatedWorkers)
                    second.startMission(true){prompt->
                        when{
                            "\nAssigned\n" in prompt && "\nimplement\n" in prompt->"""{"files":{"Main.kt":"// ready"}}"""
                            "\nAssigned\n" in prompt && "\nregression\n" in prompt->{
                                assertTrue(prompt.contains("ready"))
                                assertTrue(prompt.contains("metadata"))
                                """{"files":{"Check.kt":"// regression"}}"""
                            }
                            prompt.startsWith("Review the actual")->"""{"passed":true,"evidence":"Implementation, metadata and regression file verified by configured local commands."}"""
                            else->error("Unexpected duplicate planning/worker: "+prompt.take(80))
                        }
                    }
                    assertEquals(listOf(first.build,first.tests),commands)
                    assertEquals("// ready",storage.readText("Main.kt").text)
                    assertEquals("// metadata",storage.readText("Meta.kt").text)
                    assertEquals("// regression",storage.readText("Check.kt").text)
                    assertEquals(MissionPhase.DONE,second.mission!!.phase)
                    assertFalse(second.mission!!.running)
                }
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun autonomousTestPlannerRejectsOmittedRegressionBeforeAnySourceWrites() {
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"test-planner").toFile()
        val id=UUID.randomUUID().toString()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val prefs=context.getSharedPreferences("development-test",Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs,id)
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                var commands=0
                run.latest={ChatAccess(null,root.path,{error("unexpected tool")},{},command={_,_->commands++;"Exit 0"})}
                runBlocking{
                    run.load()
                    run.lowPower=false
                    run.retries=0
                    run.goal="Add a production class and regression test"
                    val spec=MissionSpec(GoalTarget.APK)
                    run.mission=MissionState(spec,run.goal,"test-identity",phase=MissionPhase.PLAN)
                    run.missionRunning=true
                    var plans=0
                    val result=runCatching{
                        run.develop{prompt->
                            when{
                                prompt.startsWith("Plan this")->{
                                    plans++
                                    if(plans==1)"""{"summary":"missing regression","tasks":[{"task":"production","files":["app/src/main/java/Main.kt"]}]}"""
                                    else """{"summary":"include regression","tasks":[{"task":"production","files":["app/src/main/java/Main.kt"]},{"task":"test","files":["app/src/test/java/MainTest.kt"],"after":[1]}]}"""
                                }
                                "\nAssigned\n" in prompt && "\nproduction\n" in prompt->"""{"files":{"app/src/main/java/Main.kt":"class Main"}}"""
                                "\nAssigned\n" in prompt && "\ntest\n" in prompt->"""{"files":{}}"""
                                else->error("Unexpected prompt "+prompt.take(80))
                            }
                        }
                    }
                    assertEquals(2,plans)
                    assertTrue(result.isFailure)
                    assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("omitted its runnable regression"))
                    assertFalse(storage.exists("app/src/main/java/Main.kt"))
                    assertFalse(storage.exists("app/src/test/java/MainTest.kt"))
                    assertEquals(0,commands)
                }
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun workerCannotWriteOutsideItsAssignmentOrReachBuild() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "worker-boundary").toFile()
        val id = UUID.randomUUID().toString()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val prefs = context.getSharedPreferences("development-test", Context.MODE_PRIVATE)
                ChatPermissions(AccessLevel.FULL).save(prefs, id)
                val run = DevelopmentRun(context, id, storage, prefs, ExtensionShelf(context, id), Mutex())
                var commands = 0
                run.latest = {
                    ChatAccess(null, root.path, { error("unexpected tool") }, {}, command = { _, _ ->
                        commands++
                        "Exit 0"
                    })
                }
                runBlocking {
                    run.load()
                    run.lowPower = false
                    run.goal = "Write exactly one assigned file"
                    run.build = "test -f Owned.kt"
                    run.tests = "test -f Owned.kt"
                    val failure = runCatching {
                        run.develop { prompt ->
                            if (prompt.startsWith("Plan this"))
                                """{"summary":"bounded","tasks":[{"task":"implement","files":["Owned.kt"]}]}"""
                            else {
                                assertTrue("\nAssigned\nTemporary role · Developer\nimplement" in prompt)
                                """{"files":{"Outside.kt":"// rejected"}}"""
                            }
                        }
                    }.exceptionOrNull()
                    assertTrue(failure is IllegalArgumentException && failure.message == "Unexpected path Outside.kt")
                    assertFalse(storage.exists("Owned.kt"))
                    assertFalse(storage.exists("Outside.kt"))
                    assertEquals(0, commands)
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun recoveryRespectsStaleEditsAndProjectIsolation() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"journal")
        try {
            FileManagementSystem(root).use { storage ->
                val key = UUID.randomUUID().toString()
                val records = ProjectRecords(context,key)
                records.save("drafts",mapOf("a.kt" to "draft"))
                assertEquals("draft",ProjectRecords(context,key).read("drafts")["a.kt"])
                assertTrue(ProjectRecords(context,key+"x").read("drafts").isEmpty())
                storage.writeText("a.kt","before")
                storage.writeText("b.kt","changed")
                assertTrue(runCatching { applyRevisions(storage,records,listOf(
                    Revision("a.kt","before","first"), Revision("b.kt","before","second"))) }.isFailure)
                assertEquals("before",storage.readText("a.kt").text)
                records.save("pending", mapOf("a.kt" to """{"old":"before","new":"first"}"""))
                storage.writeText("a.kt","first")
                val reviewed=pendingRecoveryPlan(storage,records)
                storage.writeText("a.kt","external")
                assertTrue(runCatching{recoverTransaction(storage,records,reviewed)}.isFailure)
                assertEquals("external",storage.readText("a.kt").text)
                assertTrue(records.read("pending").isNotEmpty())
                storage.writeText("a.kt","first")
                recoverTransaction(storage,ProjectRecords(context,key),reviewed)
                assertEquals("before",storage.readText("a.kt").text)
                assertTrue(records.read("pending").isEmpty())
                assertTrue(runCatching {
                    assignments(JSONObject("""{"tasks":[{"task":"one","files":["a.kt"]},{"task":"two","files":["a.kt"]}]}"""))
                }.isFailure)
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun chatCheckpointTracksOnlyTouchedFilesAndKeepsOriginal() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"checkpoint")
        val id = UUID.randomUUID().toString()
        try {
            FileManagementSystem(root).use { storage ->
                val prefs = context.getSharedPreferences("development-test",Context.MODE_PRIVATE)
                val run = DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex())
                storage.writeText("a.kt","original")
                runBlocking {
                    run.load()
                    run.saveAutomaticCheckpoint(setOf("a.kt"),"one")
                    storage.writeText("a.kt","intermediate")
                    storage.writeText("unrelated.kt","unrelated")
                    run.saveAutomaticCheckpoint(setOf("a.kt","new.kt"),"one")
                    storage.writeText("new.kt","created")
                    storage.writeText("a.kt","final")
                    run.inspect()
                    assertEquals(setOf(Revision("a.kt","original","final"),Revision("new.kt",null,"created")),run.changes.toSet())
                    run.applyBatch(run.changes.map { it.reverse() },false)
                    assertEquals("original",storage.readText("a.kt").text)
                    assertEquals("unrelated",storage.readText("unrelated.kt").text)
                    assertFalse(storage.exists("new.kt"))
                }
            }
        } finally { root.toFile().deleteRecursively() }
    }

    @Test fun previewFindsArtifactsAndRestrictsSharedFiles() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"outputs").toFile()
        try {
            val apk = root.resolve("app/build/outputs/apk/debug/app-debug.apk")
            apk.parentFile!!.mkdirs()
            apk.writeText("invalid")
            root.resolve("app/build/outputs/apk/androidTest").mkdir()
            root.resolve("app/build/outputs/apk/androidTest/test.apk").writeText("ignore")
            assertEquals(listOf(apk.canonicalFile),previewOutputs(root))
            val authority = context.packageName + ".previewfiles"
            assertTrue(runCatching { FileProvider.getUriForFile(context,authority,apk) }.isFailure)
            runBlocking {
                assertTrue(runCatching { stagePreview(context) { apk.inputStream() } }.isFailure)
                val fixture = InstrumentationRegistry.getInstrumentation().context
                val item = stagePreview(context) { File(fixture.applicationInfo.sourceDir).inputStream() }
                try {
                    assertEquals(fixture.packageName,item.packageName)
                    val uri = FileProvider.getUriForFile(context,authority,item.file)
                    assertEquals("content",uri.scheme)
                    assertEquals(64,item.digest.length)
                    assertNull(matchingLaunch(context,item.copy(digest = "wrong")))
                    val installed = File(context.applicationInfo.sourceDir)
                    val digest = installed.inputStream().use { digestStream(it) }
                    val own = item.copy(packageName = context.packageName, digest = digest)
                    assertEquals(context.packageName,matchingLaunch(context,own)?.component?.packageName)
                    assertNull(matchingLaunch(context,own.copy(digest = "wrong")))
                    assertTrue(runCatching { stagePreview(context) { installed.inputStream() } }.isFailure)
                } finally { item.file.delete() }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun layoutModelsImagesAndStackFrames() {
        val xml = layoutModel("main.xml","""<LinearLayout><TextView android:text="Title"/></LinearLayout>""")
        assertEquals("Title",xml.children.single().children.single().label)
        val compose = layoutModel("View.kt","""Column { Text("Hello") }""")
        assertEquals("Hello",compose.children.single().children.single().label)
        val white = Bitmap.createBitmap(20,20,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val black = Bitmap.createBitmap(15,15,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        assertEquals(0,imageDifference(white,white))
        assertEquals(100,imageDifference(white,black))
        assertEquals(listOf("src/Main.kt" to 45),crashLocations("at ui.App.onCreate(Main.kt:45)",setOf("src/Main.kt")))
    }

    @Test fun importedToolsAreDerivedFromActualSteps() {
        val item = Contribution("Build","TERMINAL sh gradlew test","Run tests")
        val manifest = JSONObject(item.encode())
        manifest.getJSONArray("items").getJSONObject(0).remove("permissions")
        val entry = readContributions(manifest.toString()).single()
        assertEquals("COMMAND",entry.manifest().getJSONArray("permissions").getString(0))
        assertEquals(item.id,entry.id)
        assertTrue(runCatching { readContributions(item.encode().replace("TERMINAL sh gradlew test","AGENT Build")) }.isFailure)
    }
}
