package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import org.json.JSONArray
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun Bench.productFactoryPage(){
    var open by rememberSaveable(run.workspace){mutableStateOf(false)}
    var batch by rememberSaveable(run.workspace){mutableStateOf("my-apps")}
    val draftSaver=remember{Saver<List<FactoryProduct>,String>(save={JSONArray(it.map{product->product.encode()}).toString()},restore={raw->runCatching{val rows=JSONArray(raw);require(rows.length()<=6);(0 until rows.length()).map{i->val row=rows.getJSONObject(i);FactoryProduct(row.getString("slug"),row.getString("title"),ProjectStarter.valueOf(row.getString("template")))}}.getOrNull()})}
    var plan by rememberSaveable(run.workspace,stateSaver=draftSaver){mutableStateOf(listOf(FactoryProduct("notes","Notes",ProjectStarter.OFFLINE_NOTES),FactoryProduct("tasks","Tasks",ProjectStarter.OFFLINE_TASKS)))}
    var slug by rememberSaveable(run.workspace){mutableStateOf("")}
    var title by rememberSaveable(run.workspace){mutableStateOf("")}
    var template by remember{mutableStateOf(ProjectStarter.OFFLINE_NOTES)}
    var name by rememberSaveable(run.workspace){mutableStateOf("")}
    var description by rememberSaveable(run.workspace){mutableStateOf("")}
    var proposed by remember(run.workspace){mutableStateOf<FactoryPlan?>(null)}
    var saved by remember(run.workspace){mutableStateOf<Map<String,FactoryPlan>>(emptyMap())}
    LaunchedEffect(open,run.workspace){if(open)runCatching{run.savedFactoryPlans()}.onSuccess{saved=it}.onFailure{report="Reusable plans unavailable."}}
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Hide AI App Factory" else "AI App Factory")}
    if(!open)return
    Note("Build a reusable batch of two to six separate native Android products, using Notes, Tasks, Calculator and Inventory templates. Give each instance a unique folder and launcher title; independent app IDs, wrapper, actual working UI and meaningful runnable unit tests. Offline manual planning or optional one reviewed model-generated typed plan; no arbitrary model code or publishing. Create each batch in a fresh folder.")
    plan.forEach{product->key(product.slug){
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Text(product.slug+" · "+product.title+" · "+product.template.title,Modifier.weight(1f))
            TextButton({plan=plan.filterNot{it.slug==product.slug}},enabled=idle){Text("Remove")}
        }
    }}
    Row(Modifier.horizontalScroll(rememberScrollState())){factoryTemplates.forEach{kind->FilterChip(kind==template,{template=kind},{Text(kind.title)},enabled=idle)}}
    OutlinedTextField(slug,{slug=it.take(32)},label={Text("Product folder slug")},enabled=idle)
    OutlinedTextField(title,{title=it.take(80)},label={Text("App launcher title")},enabled=idle)
    Button({
        runCatching{FactoryProduct(slug,title,template)}.onSuccess{product->
            if(plan.none{it.slug==product.slug}){plan=plan+product;slug="";title=""}else report="Choose a unique product slug."
        }.onFailure{report="Use a safe lowercase slug and title."}
    },enabled=idle&&plan.size<6&&slug.isNotBlank()&&title.isNotBlank()){Text("Add product instance")}
    val exact=runCatching{FactoryPlan(plan)}.getOrNull()
    OutlinedTextField(batch,{batch=it.take(32)},label={Text("New batch folder")},enabled=idle)
    operatingTask(AstraSystem.FORGE,"Review and generate reusable app batch",exact!=null){
        createFactoryBatch(batch,requireNotNull(exact))
    }
    SectionHeading("Independent distributed product builds")
    var distributedSlugs by rememberSaveable(run.workspace){mutableStateOf("")}
    val workers=configuredMissionWorkers(cfg)
    Note("Choose two or three existing product slugs from the batch, one per distinct configured compatible worker. Actual isolated remote build commands run concurrently; returned APK/report evidence individually verified. Worker order follows your saved configuration.")
    Note("Configured worker order: "+workers.joinToString{it.label}.ifBlank{"Configure workers in Builds first."})
    OutlinedTextField(distributedSlugs,{distributedSlugs=it.take(120)},label={Text("Product slugs separated by commas")},enabled=idle)
    val selectedSlugs=distributedSlugs.split(',').map(String::trim).filter{it.isNotBlank()}
    operatingTask(AstraSystem.CLOUD,"Review and run distributed product build batch",selectedSlugs.size in 2..3&&workers.size>=selectedSlugs.size){
        distributedFactoryBuild(batch,selectedSlugs,workers.take(selectedSlugs.size))
    }
    OutlinedTextField(name,{name=it.take(32)},label={Text("Reusable plan name")},enabled=idle)
    operatingTask(AstraSystem.FORGE,"Save reusable product plan",exact!=null&&name.isNotBlank()){
        saveFactoryPlan(name,requireNotNull(exact));saved=savedFactoryPlans();"Saved reusable template plan."
    }
    saved.forEach{(key,value)->
        Row{
            TextButton({actionFor(AstraSystem.FORGE,"Load reusable plan"){
                check(gate.review("Load saved product plan?",value.summary()+"\nReplace only current unsaved plan; no source changes.","Load plan"))
                plan=value.products;"Reusable draft loaded."
            }},enabled=idle){Text(key)}
            TextButton({actionFor(AstraSystem.FORGE,"Remove reusable plan"){removeFactoryPlan(key);saved=savedFactoryPlans();"Plan removed."}},enabled=idle){Text("Remove")}
        }
    }
    SectionHeading("Optional AI template planning")
    OutlinedTextField(description,{description=it.take(4000)},modifier=Modifier.fillMaxWidth().heightIn(min=100.dp,max=180.dp),label={Text("Describe the app products you need")},enabled=idle)
    operatingTask(AstraSystem.FORGE,"Review and propose a typed app factory plan",description.isNotBlank()){
        proposed=proposeFactoryPlan(description);"Structured candidate ready for review; no source written."
    }
    proposed?.let{candidate->
        Note(candidate.summary())
        operatingTask(AstraSystem.FORGE,"Use reviewed AI plan"){
            check(gate.review("Replace current product draft?",candidate.summary()+"\nOnly reusable supported product templates; no code or external actions.","Use plan"))
            plan=candidate.products;proposed=null;"Product draft updated."
        }
        TextButton({proposed=null},enabled=idle){Text("Discard proposal")}
    }
}
