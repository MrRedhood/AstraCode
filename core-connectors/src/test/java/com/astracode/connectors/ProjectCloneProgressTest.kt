package com.astracode.connectors

import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.*

class ProjectCloneProgressTest {
    @Test fun realLocalCloneReportsPhasesAndCancelsBeforeCheckout() {
        val parent=Files.createTempDirectory("clone-progress").toFile()
        try {
            val source=parent.resolve("source").apply{mkdir()}
            val git=WorkspaceGit(source);git.initialize()
            source.resolve("A.kt").writeText("class A")
            source.resolve("B.kt").writeText("class B")
            git.stage("A.kt");git.stage("B.kt")
            val head=git.commit(git.summary(),"Test","test@example.org","Fixture")
            val destination=parent.resolve("completed").apply{mkdir()}
            val progress=CopyOnWriteArrayList<ProjectCloneProgress>()
            ProjectClone.cloneNew(source.toURI().toString(),destination,progress={progress+=it})
            assertEquals(head,WorkspaceGit(destination).summary().head)
            assertEquals("class A",destination.resolve("A.kt").readText())
            assertTrue(listOf(ProjectClonePhase.PREPARING,ProjectClonePhase.FETCHING,
                ProjectClonePhase.VALIDATING,ProjectClonePhase.CHECKOUT).all{phase->progress.any{it.phase==phase}})
            assertTrue(progress.any{it.phase==ProjectClonePhase.VALIDATING&&it.completed==2&&it.total==null})
            assertTrue(progress.all{row->val total=row.total;total==null||(row.completed?:-1) in 0..total})

            val stopped=parent.resolve("stopped").apply{mkdir()}
            val cancelled=AtomicBoolean(false)
            val stoppedProgress=CopyOnWriteArrayList<ProjectCloneProgress>()
            assertFailsWith<InterruptedException> {
                ProjectClone.cloneNew(source.toURI().toString(),stopped,progress={
                    stoppedProgress+=it
                    if(it.phase==ProjectClonePhase.VALIDATING)cancelled.set(true)
                },cancelled=cancelled::get)
            }
            assertFalse(stopped.resolve("A.kt").exists())
            assertFalse(stoppedProgress.any{it.phase==ProjectClonePhase.CHECKOUT})
            assertEquals(head,git.summary().head)
            assertEquals("class B",source.resolve("B.kt").readText())

            val notStarted=parent.resolve("not-started").apply{mkdir()}
            assertFailsWith<InterruptedException>{
                ProjectClone.cloneNew(source.toURI().toString(),notStarted,cancelled={true})
            }
            assertTrue(notStarted.list().isNullOrEmpty())
        }finally{parent.deleteRecursively()}
    }

    @Test fun monitorKeepsActualUnknownAndKnownCountsWithoutRemoteTitle() {
        val progress=mutableListOf<ProjectCloneProgress>()
        val cancelled=AtomicBoolean(false)
        val monitor=CloneProgressMonitor(ProjectClonePhase.FETCHING,{progress+=it},cancelled::get)
        monitor.beginTask("Untrusted server task text",org.eclipse.jgit.lib.ProgressMonitor.UNKNOWN)
        monitor.update(3);monitor.endTask()
        assertEquals(ProjectCloneProgress(ProjectClonePhase.FETCHING,3,null),progress.last())
        monitor.beginTask("Different task",10)
        monitor.update(4);monitor.endTask()
        assertEquals(ProjectCloneProgress(ProjectClonePhase.FETCHING,4,10),progress.last())
        assertFalse(monitor.isCancelled())
        cancelled.set(true)
        assertTrue(monitor.isCancelled())
    }
}
