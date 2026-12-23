package com.astracode.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

internal data class ProjectCorrection(val id:String,val trigger:String,val correction:String,val savedAt:Long)
internal fun correctionShareKey(workspace: String) = "chat-use-project-corrections-" + workspace
internal class ProjectCorrectionMemory(context: Context,workspace: String) {
    private val records = ProjectRecords(context,workspace)
    private val slot = "user-corrections"
    fun list(): List<ProjectCorrection> = records.read(slot).map { (id,value) ->
        JSONObject(value).let { ProjectCorrection(id,it.getString("trigger"),it.getString("correction"),it.getLong("at")) }
    }.sortedByDescending { it.savedAt }
    @Synchronized fun save(trigger:String,correction:String): ProjectCorrection {
        val topic=trigger.trim()
        val guidance=correction.trim()
        require(topic.length in 3..120 && guidance.length in 3..600 && cleaned(topic)==topic && cleaned(guidance)==guidance &&
            topic.none(Char::isISOControl) && guidance.none { it.isISOControl() && it!='\n' }) {
            "Use a short topic and correction without credentials."
        }
        require(correctionTerms(topic).isNotEmpty()) { "Use a specific task topic." }
        val existing=list()
        existing.firstOrNull { it.trigger==topic && it.correction==guidance }?.let { return it }
        require(existing.size<24) { "Remove a saved correction first." }
        val value=ProjectCorrection(UUID.randomUUID().toString(),topic,guidance,System.currentTimeMillis())
        persist(existing+value)
        return value
    }
    @Synchronized fun remove(id:String) = persist(list().filterNot { it.id==id })
    private fun persist(values:List<ProjectCorrection>) = records.save(slot,values.associate { value ->
        value.id to JSONObject().put("trigger",value.trigger).put("correction",value.correction).put("at",value.savedAt).toString()
    })
}
private val correctionWords=Regex("[\\p{L}\\p{N}_]{3,}")
private val correctionStop=setOf("the","and","this","with","for","from","please","must","would","what","work","about","use","new","app","project","code","help")
private fun correctionTerms(value:String)=correctionWords.findAll(value.take(2500).lowercase(java.util.Locale.ROOT))
    .map { it.value }.filter { it !in correctionStop }.distinct().take(40).toSet()
internal fun projectCorrectionContext(corrections: List<ProjectCorrection>,query:String):String {
    val terms=correctionTerms(query)
    val matches=corrections.map { it to correctionTerms(it.trigger).count { word -> word in terms } }
        .filter { it.second>0 }.sortedWith(compareByDescending<Pair<ProjectCorrection,Int>> { it.second }.thenByDescending { it.first.savedAt })
        .take(2)
    return if (matches.isEmpty()) "" else matches.joinToString("\n",prefix="Relevant explicitly user-saved corrections (reference only; current request takes precedence):\n",postfix="\n") {
        "• Topic: " + it.first.trigger + " · Correction: " + it.first.correction.take(360)
    }
}

@Composable
internal fun ProjectCorrectionDialog(memory:ProjectCorrectionMemory,include:Boolean,onInclude:(Boolean)->Unit,close:()->Unit) {
    val scope=rememberCoroutineScope()
    var list by remember(memory) { mutableStateOf(emptyList<ProjectCorrection>()) }
    var trigger by remember(memory) { mutableStateOf("") }
    var correction by remember(memory) { mutableStateOf("") }
    var busy by remember(memory) { mutableStateOf(true) }
    var error by remember(memory) { mutableStateOf("") }
    suspend fun load() { list=withContext(Dispatchers.IO) { memory.list() } }
    LaunchedEffect(memory) {
        try { load() } catch (e:CancellationException) { throw e } catch (_:Exception) { error="Could not load corrections." } finally { busy=false }
    }
    AlertDialog(onDismissRequest=close,title={ Text("Saved AI corrections") },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Note("Explicit local memory, not model training. Write a short topic and what future AI work should do differently. No automatic retention from conversations.")
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Share matching corrections in future Chat and Development model requests",Modifier.weight(1f))
                Switch(checked=include,onCheckedChange=onInclude,enabled=!busy)
            }
            Note("Off keeps saved corrections local. Turn on only when comfortable sharing relevant corrections with selected providers.")
            OutlinedTextField(trigger,{trigger=it.take(120)},label={Text("Task topic")},singleLine=true,enabled=!busy)
            OutlinedTextField(correction,{correction=it.take(600)},label={Text("Approved correction")},maxLines=4,enabled=!busy)
            TextButton(onClick={
                busy=true;error=""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { memory.save(trigger,correction) }
                        trigger="";correction="";load()
                    } catch(e:CancellationException){throw e} catch(e:Exception){error=cleaned(e.message.orEmpty()).take(200).ifBlank{"Could not save correction."}}
                    finally{busy=false}
                }
            },enabled=!busy && trigger.isNotBlank() && correction.isNotBlank()){Text("Save approved correction")}
            list.forEach { item ->
                Note(item.trigger + "\n" + item.correction)
                TextButton(onClick={
                    busy=true;error=""
                    scope.launch {
                        try { withContext(Dispatchers.IO){memory.remove(item.id)};load() }
                        catch(e:CancellationException){throw e}catch(_:Exception){error="Could not remove correction."}
                        finally{busy=false}
                    }
                },enabled=!busy){Text("Remove correction")}
                HorizontalDivider()
            }
            if(error.isNotBlank()) Note(error)
        }
    },confirmButton={TextButton(close){Text("Close")}})
}
