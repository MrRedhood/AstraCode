package com.astracode.app

import android.content.Context
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AstraQuickActionsAndroidTest{
    @Test fun realWidgetLayoutAndVariantCorrectActions(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync{
            val view=RemoteViews(context.packageName,R.layout.astra_quick_widget).apply(context,FrameLayout(context))
            assertNotNull(view.findViewById<android.view.View>(R.id.widget_quick_terminal))
            assertNotNull(view.findViewById<android.view.View>(R.id.widget_quick_build))
            assertNotNull(view.findViewById<android.view.View>(R.id.widget_quick_search))
            assertNotNull(view.findViewById<android.view.View>(R.id.widget_quick_new))
        }
        AstraQuickAction.entries.forEach{action->
            val intent=astraQuickIntent(context,action)
            assertEquals(context.packageName,intent.component?.packageName)
            assertEquals(MainActivity::class.java.name,intent.component?.className)
            assertEquals(action,AstraQuickAction.parse(intent.action))
        }
    }
}
