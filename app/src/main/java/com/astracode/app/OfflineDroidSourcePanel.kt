package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlineDroidSourcePanel(privateProject:Boolean){
    var mode by remember{mutableStateOf("Resources")}
    var path by remember{mutableStateOf("")}
    var base by remember{mutableStateOf<Pair<String,String>?>(null)}
    var draft by remember{mutableStateOf("")}
    var kind by remember{mutableStateOf("string")}
    var name by remember{mutableStateOf("")}
    var operation by remember{mutableStateOf("add")}
    var value by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf<Revision?>(null)}
    var fields by remember{mutableStateOf<List<DroidSourceField>>(emptyList())}
    fun invalidate(){preview=null}
    SectionHeading("AstraDroid · Android source designer")
    Note("Edit exact saved Android source XML or Smali in your own private project, entirely offline. Every change is previewed and checkpointed. This does not patch an installed or signed application. Build and test after source edits.")
    choices(listOf("Resources","Manifest","Smali"),mode){
        mode=it;path="";base=null;fields=emptyList();draft="";preview=null;name="";value=""
        kind=when(it){"Manifest"->"permission";else->"string"}
        operation="add"
    }
    if(!privateProject){Note("Use a private project to edit Android sources.");return}
    OutlinedTextField(path,{path=it.take(240);base=null;fields=emptyList();invalidate()},label={Text("Saved project-relative source path")},
        enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("droid-source-path"))
    task("Load Android source",path.isNotBlank()){
        val selected=path
        val type=mode
        val source=withContext(Dispatchers.IO){
            require(isAiWorkspaceTextFile(selected)&&!isSigningMaterial(selected)){"Unsupported or protected source"}
            when(type){
                "Resources"->require(selected.matches(Regex("""(?:[^/]+/)*res/values(?:-[A-Za-z0-9_-]+)?/[^/]+\.xml"""))){"Choose res/values XML"}
                "Manifest"->require(selected.substringAfterLast('/')=="AndroidManifest.xml"){"Choose AndroidManifest.xml"}
                "Smali"->require(selected.endsWith(".smali")){"Choose a saved .smali source"}
            }
            requireNotNull(projectText(storage,selected))
        }
        val listing=withContext(Dispatchers.Default){
            when(type){"Resources"->droidResourceFields(source);"Manifest"->droidManifestFields(source);else->{droidCheckSmali(source);emptyList()}}
        }
        base=selected to source;draft=source;fields=listing;preview=null
        "Loaded "+selected
    }
    val saved=base?:return
    if(mode=="Smali"){
        OutlinedTextField(draft,{draft=it.take(65536);invalidate()},enabled=idle,label={Text("Smali source")},minLines=8,maxLines=15,modifier=Modifier.fillMaxWidth().testTag("droid-smali-source"))
        Note("Basic declaration/method block validation only; does not assemble or execute bytecode.")
    }else{
        fields.take(30).forEach{field->
            TextButton({kind=field.kind;name=field.name;value=if(mode=="Resources")field.value else "";operation=if(field.kind=="permission")"remove" else "enabled";invalidate()},enabled=idle){
                Text(field.kind+" · "+field.name+" · "+field.value.take(100))
            }
        }
        if(fields.size>30)Note("Showing 30 parsed entries; type exact name to select any supported entry.")
        choices(if(mode=="Resources")listOf("string","color","dimen","style-item")else listOf("permission","activity","service","receiver","provider","activity-alias"),kind){
            kind=it;name="";value="";operation="add";invalidate()
        }
        OutlinedTextField(name,{name=it.take(220);invalidate()},label={Text(if(kind=="style-item")"StyleName/itemName" else "Exact name")},singleLine=true,enabled=idle,modifier=Modifier.fillMaxWidth())
        if(mode=="Manifest")choices(if(kind=="permission")listOf("add","remove") else listOf("add","exported","enabled","label"),operation){operation=it;invalidate()}
        if(mode=="Resources" || (mode=="Manifest"&&kind!="permission"&&(operation!="add"||kind=="provider")))
            OutlinedTextField(value,{value=it.take(2000);invalidate()},label={Text(if(kind=="provider"&&operation=="add")"Provider authority" else "Value")},enabled=idle,modifier=Modifier.fillMaxWidth())
    }
    task("Preview source change"){
        val selected=base?:error("Load the saved source first")
        val next=withContext(Dispatchers.Default){
            when(mode){
                "Resources"->droidEditResource(selected.second,kind,name,value)
                "Manifest"->droidEditManifest(selected.second,kind,name,operation,value)
                else->{val issues=droidCheckSmali(draft);require(issues.isEmpty()){issues.joinToString("\n")};draft}
            }
        }
        if(selected.second==next){preview=null;"No change"}else{
            val change=Revision(selected.first,selected.second,next)
            require(droidExactReviewFits(change)){"Change is too large for exact review; make a smaller edit"}
            preview=change
            "Source diff is ready. Review before saving."
        }
    }
    preview?.let{change->
        SelectionContainer{Text(change.diff(),style=MaterialTheme.typography.bodySmall)}
        task("Review and save Android source"){
            val exact=preview?:error("Preview first")
            check(exact==change&&base==saved){"Change no longer current"}
            check(withContext(Dispatchers.IO){projectText(storage,change.path)==change.before}){"Source changed; load again"}
            check(gate.review("Apply reviewed Android source edit?",change.diff()+"\n\nManifest permissions/export settings may change application exposure. This does not verify assembly or runtime.","Apply"))
            checkpoint()
            applyBatch(listOf(change),false)
            base=null;fields=emptyList();draft="";preview=null
            "Saved "+change.path+". Build and test the project before release."
        }
    }
}

/** Match Revision.diff's common prefix/suffix precisely, refusing its truncation. */
internal fun droidExactReviewFits(change:Revision):Boolean{
    val old=change.before.orEmpty().lines();val next=change.after.orEmpty().lines()
    val first=(0 until minOf(old.size,next.size)).firstOrNull{old[it]!=next[it]}?:minOf(old.size,next.size)
    var last=0
    while(last+first<minOf(old.size,next.size)&&old[old.lastIndex-last]==next[next.lastIndex-last])last++
    val count=old.subList(first,old.size-last).sumOf{it.length.toLong()+3}+next.subList(first,next.size-last).sumOf{it.length.toLong()+3}
    return count<=12000
}
