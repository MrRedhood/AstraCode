package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorAppearancePersistenceTest {
    @Test fun privateCustomSettingsSurviveFreshLoad(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prior=EditorAppearancePrefs.load(context)
        try{
            val updated=LocalEditorAppearance(ligatures="Off",lineHeight=24,letterSpacing=3,cursor="Block",
                cursorTint="Amber",whitespace="Indent guides",numbers="On",syntax=false,palette="Bright",
                selection="Cyan",symbols=listOf("Tab","=>"))
            EditorAppearancePrefs.save(context,updated)
            assertEquals(updated,EditorAppearancePrefs.load(context))
        }finally{EditorAppearancePrefs.save(context,prior)}
    }
}
