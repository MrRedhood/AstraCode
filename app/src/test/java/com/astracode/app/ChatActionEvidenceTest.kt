package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity
import org.junit.Assert.*
import org.junit.Test

class ChatActionEvidenceTest {
    @Test fun toolLinksRequireSafeRecordedSuccessAndNeverTreatCommandTextAsPath() {
        assertEquals("src/Main.kt", recordedActionPath(MessageActivity(ActivityKind.EDITED,"src/Main.kt")))
        assertNull(recordedActionPath(MessageActivity(ActivityKind.EDITED,"../Main.kt")))
        assertNull(recordedActionPath(MessageActivity(ActivityKind.EDITED,"src/Main.kt",succeeded=false)))
        assertNull(recordedActionPath(MessageActivity(ActivityKind.COMMAND,"src/Main.kt")))
        assertNull(recordedActionPath(MessageActivity(ActivityKind.REMOVED,"src/Main.kt")))
        assertNull(recordedActionPath(MessageActivity(ActivityKind.READ,".git/config")))
        assertNull(recordedActionPath(MessageActivity(ActivityKind.READ,"keystore.properties")))
    }

    @Test fun elapsedTimeUsesOneStableDisplayScale() {
        assertEquals("412 ms",activityDuration(412))
        assertEquals("1.25 s",activityDuration(1250))
    }
}
