package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.buildengine.BuildDiagnostic
import com.astracode.buildengine.BuildExecutionResult

internal enum class BotBuildState(val label:String){
    Success("Build succeeded"),Failed("Build failed"),Cancelled("Build cancelled"),
    Timeout("Build timed out"),StartError("Build could not start")
}
internal data class BotBuildNotice(val state:BotBuildState,val diagnosticCount:Int,val observedAt:Long)
internal fun botBuildNotice(result:BuildExecutionResult,diagnostics:Int,observedAt:Long):BotBuildNotice =
    BotBuildNotice(when{
        result.cancelled->BotBuildState.Cancelled
        result.timedOut->BotBuildState.Timeout
        result.failureMessage!=null->BotBuildState.StartError
        result.succeeded->BotBuildState.Success
        else->BotBuildState.Failed
    }, diagnostics.coerceAtLeast(0),observedAt)

internal enum class BotNoticeTarget { Build, Terminal, Diagnostic, Approval }
internal data class BotNoticeRow(val title:String,val detail:String,val target:BotNoticeTarget,
    val diagnostic:BuildDiagnostic?=null)
internal fun botNoticeRows(build:BotBuildNotice?,building:Boolean,terminal:TerminalBotReceipt?,
    terminalBusy:Boolean,approvalPending:Boolean,diagnostics:List<BuildDiagnostic>):List<BotNoticeRow> = buildList {
    if(approvalPending)add(BotNoticeRow("Permission review pending","Use the visible request to review or decline.",BotNoticeTarget.Approval))
    if(building)add(BotNoticeRow("Build running","No result confirmed yet.",BotNoticeTarget.Build))
    else if(build!=null){
        add(BotNoticeRow(build.state.label,"Observed build result · ${build.diagnosticCount} diagnostic(s)",BotNoticeTarget.Build))
        if(build.state==BotBuildState.Failed)diagnostics.take(3).forEach{problem->
            add(BotNoticeRow("Open compiler diagnostic","Source line ${problem.line}",BotNoticeTarget.Diagnostic,problem))
        }
    }
    if(terminalBusy)add(BotNoticeRow("Terminal running","Awaiting the actual result.",BotNoticeTarget.Terminal))
    else terminal?.let{add(BotNoticeRow(it.outcome.label,"Latest local terminal receipt.",BotNoticeTarget.Terminal))}
}
internal fun botContextTip(activity:UserBotActivity):String=when(activity){
    UserBotActivity.Browse->"Touch and hold a file to access its file actions. Check the preview before batch changes."
    UserBotActivity.Edit->"Open the editor actions to search, inspect diagnostics, or save a recoverable change."
    UserBotActivity.Chat->"Review AI tool permissions before sending; offline workspace tools do not require a provider."
    UserBotActivity.Terminal->"Use terminal history and inspect exit status. A command may change the project."
    UserBotActivity.Search->"Search for a file or symbol, then open the exact result in the editor."
    UserBotActivity.Idle->"Open Projects to choose a workspace. You can edit locally before connecting a model."
}
internal enum class BotTutorialStep(val label:String,val details:String,val action:String){
    Permissions("1. Review permissions","Choose the AI actions allowed for this workspace. Nothing runs from this guide.","Open permission settings"),
    Tasks("2. Plan locally","Create and keep development tasks even without a provider.","Open project tasks"),
    Checkpoint("3. Protect your changes","Inspect existing project architecture knowledge and keep decisions local unless you opt in.","Open architecture knowledge"),
    Designer("4. Personalize","Preview a layout change and apply only when you like it. Undo restores the previous design.","Open offline UI Designer"),
    Studio("5. Meet AstraBot","Preview poses and customize the idle sequence. No prompt or tool is sent.","Open animation studio")
}
@Composable internal fun BotTutorialPanel(open:(BotTutorialStep)->Unit) {
    val context=LocalContext.current.applicationContext
    val prefs=remember(context){context.getSharedPreferences("astra_robot_tutorial_v1",Context.MODE_PRIVATE)}
    var expanded by remember{mutableStateOf(false)}
    var ordinal by remember(prefs){mutableIntStateOf(prefs.getInt("step",0).coerceIn(0,BotTutorialStep.entries.lastIndex))}
    var complete by remember(prefs){mutableStateOf(prefs.getBoolean("complete",false))}
    fun persist(){prefs.edit().putInt("step",ordinal).putBoolean("complete",complete).apply()}
    TextButton(onClick={expanded=!expanded},modifier=Modifier.testTag("bot-guide-toggle")){
        Text(if(expanded)"Hide local guide" else if(complete)"Review local guide" else "Show local guide")
    }
    if(expanded){
        val step=BotTutorialStep.entries[ordinal]
        Text(step.label,style=MaterialTheme.typography.titleSmall)
        Text(step.details,style=MaterialTheme.typography.bodySmall)
        TextButton(onClick={open(step)},modifier=Modifier.testTag("bot-guide-open")){Text(step.action)}
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
            TextButton(onClick={ordinal--;complete=false;persist()},enabled=ordinal>0){Text("Back")}
            TextButton(onClick={
                if(ordinal<BotTutorialStep.entries.lastIndex)ordinal++ else complete=true
                persist()
            },modifier=Modifier.testTag("bot-guide-next")){Text(if(ordinal==BotTutorialStep.entries.lastIndex)"Finish guide" else "Next")}
            TextButton(onClick={ordinal=0;complete=false;persist()}){Text("Restart")}
        }
        Text(if(complete)"Guide completed locally." else "Step ${ordinal+1} of ${BotTutorialStep.entries.size}",style=MaterialTheme.typography.bodySmall)
    }
}
@Composable internal fun BotLocalNoticeMenu(expanded:Boolean,dismiss:()->Unit,activity:UserBotActivity,
    rows:List<BotNoticeRow>,open:(BotNoticeRow)->Unit) {
    DropdownMenu(expanded=expanded,onDismissRequest=dismiss,modifier=Modifier.widthIn(max=300.dp)){
        Text("AstraBot · local status",Modifier.padding(horizontal=12.dp,vertical=6.dp),style=MaterialTheme.typography.titleSmall)
        Text(botContextTip(activity),Modifier.padding(horizontal=12.dp,vertical=4.dp),style=MaterialTheme.typography.bodySmall)
        if(rows.isEmpty())Text("No active or recent result in this workspace.",Modifier.padding(12.dp),style=MaterialTheme.typography.bodySmall)
        rows.forEachIndexed{index,row->
            DropdownMenuItem(text={
                Column{Text(row.title);Text(row.detail,style=MaterialTheme.typography.bodySmall)}
            },onClick={dismiss();open(row)}, enabled=row.target!=BotNoticeTarget.Approval,
                modifier=Modifier.testTag("bot-local-notice-$index"))
        }
        TextButton(onClick=dismiss,modifier=Modifier.padding(horizontal=6.dp)){Text("Close")}
    }
}
