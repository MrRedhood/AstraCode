package com.astracode.app

internal fun offlineFormatKey(workspace:String)="offline-json-format-"+contentId(workspace.toByteArray()).take(32)

/** Opt-in save formatting must never prevent the user's original save. */
internal fun offlineJsonOnSave(path:String,text:String,enabled:Boolean):String{
    if(!enabled || !path.endsWith(".json",ignoreCase=true) || !isAiWorkspaceTextFile(path) || text!=cleaned(text))return text
    return runCatching{formatOfflineJson(text)}.getOrDefault(text)
}

/** One recognized strict JSON error: a trailing comma immediately before a
 * matching closing delimiter. Preserve string literals, refuse all other
 * malformed data, and require the repaired result to parse strictly. */
internal fun repairOfflineJsonTrailingComma(raw:String):String?{
    require(raw.length<=524288 && cleaned(raw)==raw)
    if(runCatching{ContractJson(raw).parse()}.isSuccess)return null
    val out=StringBuilder(raw.length)
    var quoted=false;var escaped=false;var fixes=0
    for((index,ch) in raw.withIndex()){
        if(quoted){
            out.append(ch)
            when{escaped->escaped=false;ch=='\\'->escaped=true;ch=='"'->quoted=false}
            continue
        }
        if(ch=='"'){quoted=true;out.append(ch);continue}
        if(ch==','){
            var next=index+1
            while(next<raw.length && raw[next] in " \t\r\n")next++
            if(raw.getOrNull(next) in listOf('}',']')){
                var previous=index-1;while(previous>=0&&raw[previous] in " \t\r\n")previous--
                if(previous<0||raw[previous] in "{[,:" )return null
                fixes++;continue
            }
        }
        out.append(ch)
    }
    if(quoted||fixes==0)return null
    val candidate=out.toString()
    return if(runCatching{ContractJson(candidate).parse()}.isSuccess)candidate else null
}

internal fun affectedOfflineTests(changed:Set<String>,allPaths:Set<String>,gradleVersion:String?=null):List<String>{
    if(changed.isEmpty())return emptyList()
    val rootGradle=allPaths.any{it in setOf("settings.gradle","settings.gradle.kts","gradlew")}
    if(rootGradle){
        val modules=allPaths.filter{it.endsWith("/build.gradle")||it.endsWith("/build.gradle.kts")}
            .map{it.substringBeforeLast('/')}.filter{it.matches(Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*"))}.distinct()
        val global=changed.any{it in setOf("settings.gradle","settings.gradle.kts","gradle.properties","build.gradle","build.gradle.kts","gradlew")||it.startsWith("gradle/")}
        val touched=if(global)modules else modules.filter{module->changed.any{it.startsWith("$module/")}}
        if(touched.isEmpty())return emptyList()
        require(touched.size<=4){"Review test scope manually for more than four Gradle modules."}
        return touched.sorted().map{cachedOfflineGradleCommand(gradleVersion,":"+it.replace('/',':')+":testDebugUnitTest")}
    }
    val node="package.json" in allPaths && changed.any{it.endsWith(".js")||it.endsWith(".jsx")||it.endsWith(".ts")||it.endsWith(".tsx")||it in setOf("package.json","package-lock.json")}
    val python=changed.any{it.endsWith(".py")||it in setOf("requirements.txt","pyproject.toml")}
    return listOfNotNull(if(node)"npm_config_offline=true npm test" else null,if(python)"python -m unittest discover" else null)
}
