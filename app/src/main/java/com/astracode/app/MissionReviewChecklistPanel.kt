package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun MissionReviewChecklistPanel(state:MissionState){
    val expected=naturalMissionCriteria(state.spec.criteria)
    if(expected.isEmpty())return
    val plan=state.reviewChecklist?.takeIf{it.matchesState(state)}
    val reviewers=missionChecklistReviewRows(state)
    val supported=missionChecklistSupportedIds(state)
    val assessed=if(plan==null)emptyList()else reviewers.filter{checklistAssessmentMatches(plan,it)}
    val requiredReviewers=if(state.spec.consensusReview)2 else 1
    val reviewerCoverage=assessed.size==requiredReviewers&&
        (!state.spec.consensusReview||assessed.map{it.key}.distinct().size==2&&assessed.none{it.key in state.authorRoutes})
    Column(Modifier.fillMaxWidth().testTag("mission-review-checklist"),verticalArrangement=Arrangement.spacedBy(8.dp)){
        SectionHeading("Reviewer acceptance checklist")
        Note("Natural-language model assessments cite recorded source or check evidence. They are not independently proven behavior or substitute test results.")
        Text("${supported.size} of ${expected.size} criteria supported by required reviewer assessment(s)",
            style=MaterialTheme.typography.labelMedium)
        LinearProgressIndicator(progress={supported.size.toFloat()/expected.size},modifier=Modifier.fillMaxWidth().testTag("mission-review-checklist-progress"))
        if(plan==null){
            Note(if(state.reviewChecklist!=null)"The saved checklist no longer matches the mission source or recorded checks. No current criterion assessment is accepted."
                else "No source-bound reviewer checklist has been recorded for this mission.")
        }else{
            Note("Recorded source ${plan.sourceId.take(12)} · diff packet ${plan.packetSha.take(12)}. This is saved evidence, not a live source scan.")
            if(!state.reviewChecklistConfirmed)Note("Reviewer assessments are unconfirmed until the exact source and artifact verification completes. A paused or interrupted review does not count them as supported.")
            reviewers.filter{it.verdict!=ConsensusVerdict.ACCEPTED}.forEach{
                Note("${it.label} · ${it.verdict.name.replace('_',' ')} · ${it.evidence}")
            }
        }
        expected.take(40).forEach{criterion->
            val rows=assessed.mapNotNull{review->review.assessments.firstOrNull{it.id==criterion.id}?.let{review to it}}
            val status=when{
                criterion.id in supported->"Supported"
                rows.any{it.second.verdict==MissionChecklistVerdict.UNMET}->"Unmet"
                rows.any{it.second.verdict==MissionChecklistVerdict.INSUFFICIENT}->"Insufficient evidence"
                rows.isNotEmpty()&&reviewerCoverage&&!state.reviewChecklistConfirmed->"Awaiting source confirmation"
                rows.isNotEmpty()->"Awaiting required reviewers"
                else->"Not assessed"
            }
            OutlinedCard(Modifier.fillMaxWidth().testTag("mission-criterion-"+criterion.id)){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(criterion.id,Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                        val color=when(status){
                            "Supported"->MaterialTheme.colorScheme.primaryContainer
                            "Unmet"->MaterialTheme.colorScheme.errorContainer
                            else->MaterialTheme.colorScheme.surfaceVariant
                        }
                        Surface(color=color,shape=MaterialTheme.shapes.small){
                            Text(status,Modifier.padding(horizontal=8.dp,vertical=4.dp),style=MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(criterion.text,style=MaterialTheme.typography.bodyMedium)
                    if(rows.isEmpty())Note("Awaiting complete assessment from the required reviewer(s).")
                    else for((review,row) in rows){
                        Note("${review.label} · ${row.verdict.name.replace('_',' ')}\n${row.detail}")
                        val refs=row.refs.mapNotNull{id->plan?.references?.firstOrNull{it.id==id}}
                        if(refs.isNotEmpty())refs.forEach{ref->Note("${ref.id} · ${ref.label}")}
                        else Note("No supporting observed reference cited.")
                    }
                }
            }
        }
        if(expected.size>40)Note("Too many criteria for complete review. Shorten the list; no acceptance is inferred for omitted rows.")
    }
}
