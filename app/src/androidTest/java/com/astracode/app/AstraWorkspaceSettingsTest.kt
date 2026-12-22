package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.ui.screens.FileOrder
import org.junit.Assert.*
import org.junit.Test

class AstraWorkspaceSettingsTest {
    @Test fun settingsAndDesignArePersistedAndScoped() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("astra-workspace-ui-unit", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val first = AstraWorkspaceSettings(prefs, "first")
        assertEquals(AstraWorkspaceOptions(), first.options)
        val set = first.options.copy(tabSpaces = 4, explorerSort = FileOrder.NAME, explorerDotfiles = false,
            terminalScrollback = 5000, terminalFont = 17, terminalQuickKeys = false, chatTokens = false, idleGestures = false)
        first.save(set)
        assertEquals(set, AstraWorkspaceSettings(prefs, "first").options)
        assertEquals(AstraWorkspaceOptions(), AstraWorkspaceSettings(prefs, "second").options)
        val designs = AstraDesignStore(prefs, "first")
        val initial = designs[DesignScreen.Editor]
        designs.apply(initial.move("find", -2).visible("snippets",false).copy(zoom=110))
        val reopened = AstraDesignStore(prefs, "first")
        assertEquals(listOf("find", "source"), reopened[DesignScreen.Editor].visibleOrder)
        assertEquals(110, reopened[DesignScreen.Editor].zoom)
        assertTrue(reopened.canUndo(DesignScreen.Editor))
        reopened.undo(DesignScreen.Editor)
        assertEquals(initial, AstraDesignStore(prefs, "first")[DesignScreen.Editor])
        assertEquals(ScreenDesign(DesignScreen.Chat), reopened[DesignScreen.Chat])
    }
}
