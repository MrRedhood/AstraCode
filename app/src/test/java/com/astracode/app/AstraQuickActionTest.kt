package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AstraQuickActionTest{
    @Test fun directsOnlyExplicitNavigationActions(){
        assertEquals(AstraQuickAction.TERMINAL,AstraQuickAction.parse("com.astracode.quick.TERMINAL"))
        assertEquals(AstraQuickAction.NEW_PROJECT,AstraQuickAction.parse("com.astracode.quick.NEW_PROJECT"))
        for(raw in listOf("android.intent.action.MAIN","com.astracode.quick.RUN","com.astracode.quick.BUILD;rm","content://secret"))assertNull(AstraQuickAction.parse(raw))
        assertEquals(4,AstraQuickAction.entries.map{it.action}.distinct().size)
    }
}
