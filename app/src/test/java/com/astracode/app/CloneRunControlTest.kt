package com.astracode.app

import com.astracode.connectors.ProjectClonePhase
import com.astracode.connectors.ProjectCloneProgress
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class CloneRunControlTest {
    @Test fun cancellationAndAtomicPublicationAreMutuallyExclusive() {
        val cancelled=CloneRunControl()
        cancelled.report(ProjectCloneProgress(ProjectClonePhase.FETCHING,2,5))
        assertTrue(cancelled.requestCancel())
        assertFalse(cancelled.requestCancel())
        assertTrue(cancelled.isCancelled())
        assertTrue(cancelled.snapshot().stopping)
        assertFalse(cancelled.snapshot().canCancel)
        cancelled.report(ProjectCloneProgress(ProjectClonePhase.CHECKOUT))
        assertEquals(ProjectClonePhase.FETCHING,cancelled.snapshot().progress.phase)
        assertTrue(runCatching{cancelled.beginPublication()}.exceptionOrNull() is CancellationException)

        val publishing=CloneRunControl()
        publishing.beginPublication()
        assertEquals(ProjectClonePhase.PUBLISHING,publishing.snapshot().progress.phase)
        assertFalse(publishing.snapshot().canCancel)
        assertFalse(publishing.requestCancel())
        assertFalse(publishing.isCancelled())
    }
}
