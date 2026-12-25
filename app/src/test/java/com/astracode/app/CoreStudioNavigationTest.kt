package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class CoreStudioNavigationTest {
    @Test fun retiredWorkstationsCannotOpenThroughLegacyPageIds(){
        val settings=AstraExperiencePrefs()
        for(page in listOf(StudioPage.WORKBENCH,StudioPage.AUTO,StudioPage.INSPECT,StudioPage.VISUAL)){
            assertFalse(page in coreStudioPages)
            assertEquals(StudioPage.BUILD,coreStudioPage(page,settings))
        }
        for(page in listOf(StudioPage.BUILD,StudioPage.SOURCE,StudioPage.TOOLS,
            StudioPage.AGENTS,StudioPage.EXTENSIONS,StudioPage.PREVIEW,StudioPage.GIT)){
            assertTrue(page in coreStudioPages)
            assertEquals(page,coreStudioPage(page,settings))
        }
    }
}
