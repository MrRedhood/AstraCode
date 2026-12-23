package com.astracode.app

import org.json.JSONObject

private val portableNames=PhoneRuntime.packages.flatMap{it.packages.split(' ')}.filter{it.isNotBlank() && it!="tur-repo"}.toSet()
private val portablePackage=Regex("[a-z0-9][a-z0-9+.-]{0,79}")
private val portableVersion=Regex("[A-Za-z0-9][A-Za-z0-9.+:~_-]{0,119}")
private val portableToolNames=setOf("java","javac","node","npm","python","flutter","dart")
private val portableMarkers=portableToolNames+setOf("wrapper","react-wrapper")
private val portableHash=Regex("[a-f0-9]{64}")
private fun portableMarker(value:String)=value in portableMarkers || value.matches(Regex("sdk[0-9]{2}"))
private fun portablePlatform(value:String)=value.matches(Regex("[A-Za-z0-9_.-]{1,40}/[A-Za-z0-9_.-]{1,40}"))
private fun portableManifestPath(path:String):Boolean {
    if(!path.matches(Regex("[A-Za-z0-9_./+-]{1,240}")) || path.split('/').any{it.isBlank() || it==".." || it=="."})return false
    val name=path.substringAfterLast('/')
    return name in setOf("build.gradle","build.gradle.kts","settings.gradle","settings.gradle.kts","gradle-wrapper.properties","libs.versions.toml",
        "gradle.lockfile","package.json","package-lock.json","npm-shrinkwrap.json","yarn.lock","pnpm-lock.yaml","pubspec.yaml","pubspec.lock",
        "pyproject.toml","requirements.txt","poetry.lock","uv.lock",".nvmrc",".python-version")
}
internal fun portableManifestHashes(files:Map<String,String>):Map<String,String> {
    val selected=files.filterKeys(::portableManifestPath)
    require(selected.size in 1..200) { "No bounded set of supported project manifests." }
    return selected.toSortedMap().mapValues{contentId(it.value.toByteArray())}
}
internal data class RuntimeRecipe(
    val profile:DevProfile,val platform:String,val required:Set<String>,val versions:Map<String,String>,
    val packages:Map<String,String>,val manifests:Map<String,String>,
    val compile:String,val verify:String,val output:String
) {
    fun validate() {
        require(portablePlatform(platform) && required.isNotEmpty() && required.size<=20 && required.all(::portableMarker))
        require(versions.keys==required.intersect(portableToolNames) && versions.values.all{RuntimeVersion.parse(it)?.toString()==it})
        require(packages.keys.all{it in portableNames} && packages.values.all{it.matches(portableVersion)})
        require(manifests.size in 1..200 && manifests.keys.all(::portableManifestPath) && manifests.values.all{it.matches(portableHash)})
        require(listOf(compile,verify).all{it.isNotBlank() && it.length<=1800 && cleaned(it)==it &&
            !Regex("(?i)(?:[a-z][a-z0-9+.-]*://[^\\s/@]+:[^\\s/@]+@|ASTRA_SECRET_|\\b(?:TOKEN|PASSWORD|API_KEY|SECRET)\\s*=)").containsMatchIn(it)})
        checkedOutput(output)
    }
    fun encode():String {
        validate()
        return JSONObject().put("format","astra-runtime-recipe-1").put("profile",profile.name).put("platform",platform)
            .put("required",org.json.JSONArray(required.sorted())).put("versions",JSONObject(versions.toSortedMap()))
            .put("packages",JSONObject(packages.toSortedMap())).put("manifests",JSONObject(manifests.toSortedMap()))
            .put("compile",compile).put("verify",verify).put("output",output).toString(2)
    }
    companion object {
        fun decode(raw:String):RuntimeRecipe {
            require(raw.length in 1..100000)
            val obj=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid portable recipe.")
            require(obj.keys==setOf("format","profile","platform","required","versions","packages","manifests","compile","verify","output"))
            require(obj["format"]=="astra-runtime-recipe-1")
            fun text(key:String)=obj[key] as? String ?:error("Missing recipe $key.")
            fun strings(key:String):Map<String,String> = (obj[key] as? Map<*,*> ?:error("Invalid recipe $key.")).entries
                .associate { (k,v)-> (k as? String ?:error("Invalid key.")) to (v as? String ?:error("Invalid value.")) }
            val markers=(obj["required"] as? List<*>)?.map{it as? String ?:error("Invalid runtime marker.")} ?:error("Missing required runtime.")
            require(markers.distinct().size==markers.size)
            return RuntimeRecipe(DevProfile.valueOf(text("profile")),text("platform"),markers.toSet(),strings("versions"),strings("packages"),
                strings("manifests"),text("compile"),text("verify"),text("output")).also{it.validate()}
        }
    }
}
internal data class RecipeObservation(val platform:String,val runtime:RuntimeObservations,val packages:Map<String,String>,val apt:Boolean)
internal fun recipeProbe(requirements:RuntimeRequirements):String=runtimeVersionProbe(requirements)+buildString {
    appendLine("""printf 'ASTRA_PLATFORM:%s/%s\n' "$(uname -s)" "$(uname -m)"
if command -v dpkg-query >/dev/null 2>&1; then
 if command -v apt-get >/dev/null 2>&1; then printf 'ASTRA_APT:yes\n'; fi
 for p in ${portableNames.sorted().joinToString(" ")}; do
   result=$(dpkg-query -W -f='${'$'}{Version}\t${'$'}{Status}' "${'$'}p" 2>/dev/null) || continue
   case "${'$'}result" in *'install ok installed') printf 'ASTRA_PACKAGE:%s:%s\n' "${'$'}p" "$(printf '%s' "${'$'}result" | cut -f 1)";; esac
 done
fi""")
}
internal fun parseRecipeObservation(output:String):RecipeObservation {
    val platform=output.lines().filter{it.startsWith("ASTRA_PLATFORM:")}.singleOrNull()?.removePrefix("ASTRA_PLATFORM:").orEmpty()
    require(portablePlatform(platform)) { "No unambiguous runtime platform observed." }
    val packages=linkedMapOf<String,String>()
    output.lines().filter{it.startsWith("ASTRA_PACKAGE:")}.forEach { line ->
        val text=line.removePrefix("ASTRA_PACKAGE:");val name=text.substringBefore(':');val version=text.substringAfter(':')
        require(name in portableNames && version.matches(portableVersion) && name !in packages)
        packages[name]=version
    }
    return RecipeObservation(platform,observedRuntimeVersions(output),packages,output.lines().count{it=="ASTRA_APT:yes"}==1)
}
internal fun makeRuntimeRecipe(requirements:RuntimeRequirements,files:Map<String,String>,observation:RecipeObservation,
                               compile:String,verify:String,output:String):RuntimeRecipe {
    require(assessRuntime(requirements,observation.runtime).compatible) { "Capture only a compatible observed runtime." }
    val required=requirements.candidate.required
    return RuntimeRecipe(requirements.candidate.profile,observation.platform,required,
        observation.runtime.versions.filterKeys{it in required}.mapValues{it.value.toString()},observation.packages,
        portableManifestHashes(files),compile,verify,output).also{it.validate()}
}
internal data class RecipeComparison(val issues:List<String>,val missingPackages:Map<String,String>,val conflictingPackages:Set<String>,val sameInputs:Boolean)
internal fun compareRuntimeRecipe(recipe:RuntimeRecipe,requirements:RuntimeRequirements,files:Map<String,String>,observation:RecipeObservation):RecipeComparison {
    recipe.validate()
    val issues=mutableListOf<String>()
    val sameInputs=recipe.profile==requirements.candidate.profile && recipe.platform==observation.platform &&
        recipe.manifests==portableManifestHashes(files) && recipe.required==requirements.candidate.required
    if(!sameInputs)issues+="Project manifests, runtime stack, required files or platform differ."
    val current=assessRuntime(requirements,observation.runtime);if(!current.compatible)issues+=current.details
    recipe.versions.forEach{(tool,value)-> if(observation.runtime.versions[tool]?.toString()!=value)issues+="$tool expected $value, observed "+(observation.runtime.versions[tool]?.toString()?:"missing")}
    val missing=recipe.packages.filterKeys{it !in observation.packages}
    val conflicts=recipe.packages.keys.filter{it in observation.packages && recipe.packages[it]!=observation.packages[it]}.toSet()
    if(conflicts.isNotEmpty())issues+="Installed package versions differ: "+conflicts.sorted().joinToString()
    if(missing.isNotEmpty())issues+="Missing captured packages: "+missing.keys.sorted().joinToString()
    return RecipeComparison(issues,missing,conflicts,sameInputs)
}
internal fun aptRecipeCommand(packages:Map<String,String>,simulate:Boolean):String {
    require(packages.size in 1..100 && packages.keys.all{it.matches(portablePackage)} && packages.values.all{it.matches(portableVersion)})
    return "LC_ALL=C apt-get "+(if(simulate)"-s " else "-y ")+"--no-upgrade --no-remove install "+packages.toSortedMap().entries.joinToString(" "){shellQuote(it.key+"="+it.value)}
}
internal fun parseAptRecipePlan(requested:Map<String,String>,raw:String):Map<String,String> {
    require(requested.isNotEmpty() && raw.length<=25000)
    val result=linkedMapOf<String,String>()
    val summary=Regex("""(?m)^(\d+) upgraded, (\d+) newly installed, (\d+) to remove.*$""").findAll(raw).toList().singleOrNull()
        ?:error("No complete package simulation summary.")
    val (upgraded,added,removed)=summary.destructured
    require(upgraded=="0" && removed=="0") { "Plan changes installed packages." }
    raw.lines().forEach { line ->
        if(line.startsWith("Remv ") || line.startsWith("Purg "))error("Plan removes installed packages.")
        if(line.startsWith("Inst ")) {
            val match=Regex("""Inst ([a-z0-9][a-z0-9+.-]{0,79}) \(([^\s)]+)(?:\s+[^)]*)?\)""").matchEntire(line)
                ?:error("Plan upgrades or uses unsupported package identity.")
            val (name,version)=match.destructured
            require(version.matches(portableVersion) && name !in result && result.size<100)
            result[name]=version
        }
    }
    require(added.toIntOrNull()==result.size) { "Incomplete simulation package list." }
    require(requested.all{(name,version)->result[name]==version}) { "Simulation did not select exact missing packages." }
    return result
}
