package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard
import com.astracode.connectors.AiTokenUsage
import com.astracode.connectors.AiStreamEvent
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal val factoryTemplates=listOf(ProjectStarter.OFFLINE_NOTES,ProjectStarter.OFFLINE_TASKS,ProjectStarter.OFFLINE_CALCULATOR,ProjectStarter.OFFLINE_INVENTORY)
internal data class FactoryProduct(val slug:String,val title:String,val template:ProjectStarter){
    init{
        require(slug.matches(Regex("[a-z][a-z0-9_-]{0,31}"))&&title.length in 1..80&&title.first().isLetterOrDigit()&&cleaned(title)==title&&title.none(Char::isISOControl)&&ExternalInstructionGuard.detect(title).isEmpty()&&template in factoryTemplates)
    }
    fun encode()=JSONObject().put("slug",slug).put("title",title).put("template",template.name)
}
internal data class FactoryPlan(val products:List<FactoryProduct>){
    init{require(products.size in 2..6&&products.map{it.slug}.distinct().size==products.size&&products.map{it.title.lowercase()}.distinct().size==products.size)}
    fun encode()=JSONObject().put("products",JSONArray(products.map{it.encode()})).toString()
    fun summary()=products.joinToString("\n"){it.slug+" · "+it.title+" · "+it.template.title}
    companion object{
        fun decode(raw:String):FactoryPlan{
            require(raw.length<=10000&&ContractJson(raw).parse() is Map<*,*>)
            val obj=JSONObject(raw);require(obj.keys().asSequence().toSet()==setOf("products"))
            val rows=obj.getJSONArray("products");require(rows.length() in 2..6)
            return FactoryPlan((0 until rows.length()).map{i->
                val row=rows.getJSONObject(i);require(row.keys().asSequence().toSet()==setOf("slug","title","template"))
                FactoryProduct(row.getString("slug"),row.getString("title"),ProjectStarter.valueOf(row.getString("template")))
            })
        }
    }
}
internal fun factoryBuildScriptFor(plan:FactoryPlan):String="""#!/bin/sh
set -eu
for product in ${plan.products.joinToString(" "){shellQuote(it.slug)}}; do
    (
        cd "products/${'$'}product"
        apk=app/build/outputs/apk/debug/app-debug.apk
        marker=${'$'}(mktemp)
        trap 'rm -f "${'$'}marker"' EXIT
        sh gradlew --no-daemon --build-cache clean assembleDebug testDebugUnitTest
        test -s "${'$'}apk"
        test "${'$'}apk" -nt "${'$'}marker"
        grep -Eq 'tests="[1-9][0-9]*"' app/build/test-results/testDebugUnitTest/TEST-*.xml
        printf '\nProduct %s complete: ' "${'$'}product"
        sha256sum "${'$'}apk"
    )
done
""".trimIndent()+"\n"
internal fun populateFactoryPlan(files:FileManagementSystem,assets:android.content.res.AssetManager,plan:FactoryPlan){
    require(files.listDirectory().isEmpty())
    plan.products.forEach{product->product.template.populateAt(files,assets,"products/"+product.slug+"/",product.title)}
    files.writeText("factory-plan.json",plan.encode())
    files.writeText("README.md","# Astra reusable Android factory\n\n"+plan.summary()+"\n\nEach product has an independent app ID, Gradle wrapper and runnable template tests. Review and run sh build-products.sh from this batch root. No signing, upload or provider use. Customize exact product directory separately.\n")
    files.writeText("build-products.sh",factoryBuildScriptFor(plan))
}
internal suspend fun DevelopmentRun.createFactoryBatch(batch:String,plan:FactoryPlan):String{
    val root=projectRoot();require(ChatTool.CREATE in enabled()&&!dirty()&&!pending)
    require(batch.matches(Regex("[a-z][a-z0-9_-]{0,31}")))
    val parent=File(root,"factory-batches");val target=File(parent,batch)
    require(parent.canonicalFile==parent.absoluteFile&&!target.exists())
    check(gate.review("Create reusable Android product batch?","factory-batches/"+batch+"\n"+plan.summary()+
        "\nUnique application IDs, complete independent wrappers, generated source and runnable template tests. No existing product overwritten, no build or provider request. Reviewed batch script:\n"+factoryBuildScriptFor(plan),"Generate products"))
    withContext(Dispatchers.IO){
        require(parent.canonicalFile==parent.absoluteFile&&!target.exists())
        Files.createDirectories(parent.toPath())
        val stage=Files.createTempDirectory(parent.toPath(),".factory-").toFile().canonicalFile
        try{
            FileManagementSystem(stage.toPath()).use{populateFactoryPlan(it,app.assets,plan)}
            require(!target.exists());Files.move(stage.toPath(),target.toPath())
        }finally{if(stage.exists())eraseCanvasPreview(stage)}
    }
    refresh(plan.products.associate{"factory-batches/$batch/products/${it.slug}/app/build.gradle.kts" to com.astracode.connectors.ActivityKind.CREATED})
    return "Generated "+plan.products.size+" independent apps in factory-batches/"+batch+". Review and run sh build-products.sh inside batch to build/test."
}
private const val factoryPlanSlot="factory-product-plans"
internal suspend fun DevelopmentRun.savedFactoryPlans():Map<String,FactoryPlan> = withContext(Dispatchers.IO){records.read(factoryPlanSlot).mapValues{FactoryPlan.decode(it.value)}}
internal suspend fun DevelopmentRun.saveFactoryPlan(name:String,plan:FactoryPlan){
    require(name.matches(Regex("[a-z][a-z0-9_-]{0,31}")))
    withContext(Dispatchers.IO){
        val plans=records.read(factoryPlanSlot);require(name !in plans && plans.size<8){"Choose a fresh reusable plan name; maximum eight."}
        records.save(factoryPlanSlot,plans+(name to plan.encode()))
    }
}
internal suspend fun DevelopmentRun.removeFactoryPlan(name:String){
    check(gate.review("Remove reusable product plan?",name+"\nSaved plan only; generated projects unchanged.","Remove plan"))
    withContext(Dispatchers.IO){records.save(factoryPlanSlot,records.read(factoryPlanSlot)-name)}
}
internal suspend fun DevelopmentRun.proposeFactoryPlan(description:String):FactoryPlan{
    require(route.cli==null&&description.length in 1..4000&&cleaned(description)==description&&ExternalInstructionGuard.detect(description).isEmpty())
    val selected=route;val url=withContext(Dispatchers.IO){checkedPrimaryEndpoint(selected)}
    val prompt="Propose 2 to 6 independent Android product instances using only these reusable templates: "+factoryTemplates.joinToString{it.name+" ("+it.hint+")"}+
        ". Return ONLY JSON {products:[{slug:string,title:string,template:exact enum}]} with distinct lowercase slugs; no code, tools, commands or external URLs. Supported templates only. User description:\n"+description
    check(gate.review("Generate structured product template plan?",developmentRouteLabel(selected.provider,selected.model,url)+"\n"+prompt+"\nOne model request may incur cost. No source, files or other context attached; plan preview only.","Generate plan"))
    withContext(Dispatchers.IO){checkedPrimaryEndpoint(selected,url)}
    check(calls<24);calls++;budget.account(prompt,tokenLimit)
    val usageLabel=selected.label+" / "+selected.model+" · Factory plan"
    developmentUsage.record(usageLabel,developmentTokenEstimate(prompt),false)
    var metered:AiTokenUsage?=null;var returned:String?=null
    try{
        val response=cancellableProviderRequest(ai::cancelActiveRequests){
            checkedPrimaryEndpoint(selected,url)
            ai.sendChatMessage(selected.provider,selected.model,url,"",prompt,maxOutputTokens=2000){event->if(event is AiStreamEvent.Usage)metered=event.usage}
        }
        returned=response;budget.account(response,tokenLimit)
        return FactoryPlan.decode(response.trim().removePrefix("```json").removeSuffix("```").trim())
    }finally{withContext(NonCancellable){runCatching{developmentUsage.outcome(usageLabel,returned?.let(::developmentTokenEstimate)?:0L,returned!=null,metered)}.onFailure{event("Factory plan usage outcome not recorded")}}}
}
