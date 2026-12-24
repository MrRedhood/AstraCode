package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiProvider
import org.junit.Assert.*
import org.junit.Test

class LegacyPlannerRouteGuardUiTest{
    @Test fun customReviewDoesNotFollowEditedEndpointOrDifferentConversation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val prefs=context.getSharedPreferences("legacy-planner-route-guard-test",Context.MODE_PRIVATE)
        val custom=AiProvider.OPENAI_COMPATIBLE
        val a="https://planner-a.invalid/v1"
        val b="https://planner-b.invalid/v1"
        try{
            prefs.edit().clear().commit()
            assertFalse(legacyPlannerRouteReviewed(prefs,"first",custom,"fixture",a))
            reviewLegacyPlannerRoute(prefs,"first",custom,"fixture",a)
            assertTrue(legacyPlannerRouteReviewed(prefs,"first",custom,"fixture",a))
            assertFalse(legacyPlannerRouteReviewed(prefs,"first",custom,"fixture",b))
            assertFalse(legacyPlannerRouteReviewed(prefs,"second",custom,"fixture",a))
            assertFalse(legacyPlannerRouteReviewed(prefs,"first",custom,"different",a))
            prefs.edit().putString("base_url_custom",b).commit()
            assertFalse(legacyPlannerRouteReviewed(prefs,"first",custom,"fixture",a))
            assertFalse(legacyPlannerRouteReviewed(prefs,"first",custom,"fixture",b))
            reviewLegacyPlannerRoute(prefs,"first",custom,"fixture",b)
            assertTrue(legacyPlannerRouteReviewed(prefs,"first",custom,"fixture",b))
            reviewLegacyPlannerRoute(prefs,null,custom,"first-model",a)
            assertTrue(legacyPlannerRouteReviewed(prefs,null,custom,"first-model",a))
            prefs.edit().putString("model_custom","second-model").commit()
            assertFalse(legacyPlannerRouteReviewed(prefs,null,custom,"second-model",a))
            reviewLegacyPlannerRoute(prefs,null,custom,"first-model",a)
            transferReviewedLegacyPlannerRoute(prefs,null,"created",custom,"first-model",a)
            assertTrue(legacyPlannerRouteReviewed(prefs,"created",custom,"first-model",a))
            assertFalse(legacyPlannerRouteReviewed(prefs,"created",custom,"second-model",a))
            assertTrue(legacyPlannerRouteReviewed(prefs,"anything",AiProvider.OPENAI,"fixture",""))
            assertFalse(legacyPlannerSecondaryRoutesAllowed(true,listOf(custom.id),emptyList()))
            assertFalse(legacyPlannerSecondaryRoutesAllowed(false,emptyList(),listOf(custom)))
            assertTrue(legacyPlannerSecondaryRoutesAllowed(true,listOf(AiProvider.OPENAI.id),listOf(AiProvider.ANTHROPIC)))
        }finally{prefs.edit().clear().commit()}
    }
}
