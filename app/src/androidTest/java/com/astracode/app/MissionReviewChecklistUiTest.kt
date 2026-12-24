package com.astracode.app

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Rule
import org.junit.Test

class MissionReviewChecklistUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun showsObservedReferencesAndUnresolvedStatusAsModelOpinionAndWithholdsStaleRows(){
        val criteria="Marker source is present\nDevice behavior meets expectation"
        val spec=MissionSpec(GoalTarget.CUSTOM,criteria=criteria)
        val files=mapOf("Demo.kt" to "// marker")
        val snapshot=ReviewSnapshot(buildSourceReviewPacket(listOf(Revision("Demo.kt",null,"// marker"))),sourceFingerprint(files))
        val checks=MissionCheckEvidence(true,true)
        val state=MissionState(spec,"Marker goal","identity",phase=MissionPhase.REVIEW,sourceId=snapshot.sourceId,
            checks=checks,requirements=evaluateMissionRequirements(criteria,files,checks,spec),authorProvenanceId="a".repeat(32))
        val checklist=requireNotNull(buildMissionReviewChecklist(state,snapshot))
        val review=parseIndependentReview("b".repeat(64),"Configured reviewer (not independent)",
            """{"passed":false,"evidence":"Device proof unavailable.","criteria":[{"id":"C1","status":"SUPPORTED","refs":["S1"],"evidence":"Marker appears in the eligible saved text."},{"id":"C2","status":"INSUFFICIENT","refs":[],"evidence":"No authorized device result was recorded."}]}""",checklist)
        var visible by mutableStateOf(state.copy(reviewChecklist=checklist,singleChecklistReview=review,reviewChecklistConfirmed=false))
        compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){MissionReviewChecklistPanel(visible)}}}
        compose.onNodeWithTag("mission-review-checklist").assertExists()
        compose.onNodeWithText("0 of 2 criteria supported by required reviewer assessment(s)").assertExists()
        compose.onNodeWithText("Awaiting source confirmation").assertExists()
        compose.onNodeWithText("Insufficient evidence").assertExists()
        compose.onNodeWithText("unconfirmed until the exact source",substring=true).assertExists()
        compose.onNodeWithText("S1 · Changed eligible text: Demo.kt").assertExists()
        compose.runOnIdle{visible=visible.copy(reviewChecklistConfirmed=true)}
        compose.onNodeWithText("1 of 2 criteria supported by required reviewer assessment(s)").assertExists()
        compose.onNodeWithTag("mission-review-checklist-progress").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,ProgressBarRangeInfo(0.5f,0f..1f)))
        compose.onNodeWithText("Supported").assertExists()
        compose.onNodeWithText("Insufficient evidence").assertExists()
        compose.onNodeWithText("S1 · Changed eligible text: Demo.kt").assertExists()
        compose.onNodeWithText("No authorized device result was recorded.",substring=true).assertExists()
        compose.onNodeWithText("not independently proven behavior",substring=true).assertExists()
        compose.runOnIdle{visible=visible.copy(sourceId="f".repeat(64))}
        compose.onNodeWithText("0 of 2 criteria supported by required reviewer assessment(s)").assertExists()
        compose.onNodeWithText("no longer matches the mission source",substring=true).assertExists()
        compose.onAllNodesWithText("Not assessed").assertCountEquals(2)
        compose.onAllNodesWithText("S1 · Changed eligible text: Demo.kt").assertCountEquals(0)
    }
}
