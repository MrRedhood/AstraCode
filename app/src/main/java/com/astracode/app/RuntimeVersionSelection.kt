package com.astracode.app

internal data class RuntimeVersion(val major:Int,val minor:Int=0,val patch:Int=0):Comparable<RuntimeVersion> {
    override fun compareTo(other:RuntimeVersion)=compareValuesBy(this,other,RuntimeVersion::major,RuntimeVersion::minor,RuntimeVersion::patch)
    override fun toString()="$major.$minor.$patch"
    companion object {
        fun parse(raw:String):RuntimeVersion? {
            val parts=raw.removePrefix("v").split('.')
            if(parts.size !in 1..3)return null
            val values=parts.map{it.toIntOrNull()?.takeIf{n->n in 0..10000} ?:return null}
            return RuntimeVersion(values[0],values.getOrElse(1){0},values.getOrElse(2){0})
        }
    }
}
/** Bounded common npm, Dart and Python numeric range subset. Unknown or ambiguous syntax never auto-selects. */
internal fun runtimeVersionMatches(version:RuntimeVersion,constraint:String):Boolean? {
    val raw=constraint.trim()
    if(raw.isEmpty() || raw.length>200)return null
    val options=raw.split("||")
    if(options.size>5)return null
    val results=mutableListOf<Boolean>()
    for(option in options) {
        val text=option.trim().replace(Regex("([><=~^]+)\\s+"),"$1")
        val parts=text.split(Regex("[\\s,]+")).filter{it.isNotBlank()}
        if(parts.isEmpty() || parts.size>12)return null
        var match=true
        for(token in parts) {
            if(token=="*")continue
            val wildcard=Regex("(\\d+)(?:\\.(\\d+))?\\.[xX*]").matchEntire(token)
            if(wildcard!=null) {
                val major=wildcard.groupValues[1].toIntOrNull() ?:return null
                val minor=wildcard.groupValues[2].toIntOrNull()
                match=match && version.major==major && (minor==null || version.minor==minor);continue
            }
            val parsed=Regex("(>=|<=|==|~=|[><=~^])?(v?\\d+(?:\\.\\d+){0,2})").matchEntire(token) ?:return null
            val operator=parsed.groupValues[1];val literal=parsed.groupValues[2];val value=RuntimeVersion.parse(literal) ?:return null
            val count=literal.count{it=='.'}+1
            val ok=when(operator) {
                ">="->version>=value
                "<="->version<=value
                ">"->version>value
                "<"->version<value
                "==","="->version==value
                "^"-> {
                    val end=when { value.major>0 || count==1->RuntimeVersion(value.major+1);value.minor>0 || count==2->RuntimeVersion(0,value.minor+1);else->RuntimeVersion(0,0,value.patch+1) }
                    version>=value && version<end
                }
                "~"->version>=value && version<(if(count==1)RuntimeVersion(value.major+1) else RuntimeVersion(value.major,value.minor+1))
                "~="-> {
                    if(count<2)return null
                    version>=value && version<(if(count==2)RuntimeVersion(value.major+1) else RuntimeVersion(value.major,value.minor+1))
                }
                else->when(count) {
                    1->version.major==value.major
                    2->version.major==value.major && version.minor==value.minor
                    else->version==value
                }
            }
            match=match && ok
        }
        results+=match
    }
    return results.any{it}
}

internal data class RuntimeRequirements(val candidate:RuntimeCandidate,val versions:Map<String,List<String>>,val unresolved:List<String>)
internal fun runtimeRequirements(candidate:RuntimeCandidate,files:Map<String,String>):RuntimeRequirements {
    val requirements=linkedMapOf<String,MutableList<String>>();val unresolved=mutableListOf<String>()
    fun need(tool:String,value:String?) {
        if(value==null)return
        if(runtimeVersionMatches(RuntimeVersion(1),value)==null)unresolved+="Unsupported $tool version expression: "+cleaned(value).take(100)
        else requirements.getOrPut(tool){mutableListOf()}+=value
    }
    if(candidate.profile in setOf(DevProfile.WEB,DevProfile.REACT)) {
        val manifest=runCatching { ContractJson(files.getValue("package.json")).parse() as? Map<*,*> }.getOrNull()
        if(manifest==null)unresolved+="Package manifest is not strict JSON."
        val engines=manifest?.get("engines")
        if(engines is Map<*,*>) for(tool in listOf("node","npm")) {
            if(tool in engines) {
                val value=engines[tool] as? String
                if(value==null)unresolved+="Non-text $tool engine expression" else need(tool,value)
            }
        } else if(engines!=null)unresolved+="Unsupported package engines declaration."
        val nodeVersion=files[".nvmrc"]?.trim()
        if(nodeVersion!=null)need("node",nodeVersion)
    }
    if(candidate.profile==DevProfile.PYTHON) {
        val source=files["pyproject.toml"].orEmpty()
        val rows=Regex("""(?m)^\s*requires-python\s*=\s*([^\r\n]+)""").findAll(source).map{it.groupValues[1].trim()}.toList()
        if(rows.size>1)unresolved+="Multiple requires-python declarations."
        else if(rows.isNotEmpty()) {
            val value=rows.single()
            val match=Regex("""^["']([^"']+)["']\s*(?:#.*)?$""").matchEntire(value)
            if(match==null)unresolved+="Unsupported requires-python declaration." else need("python",match.groupValues[1])
        }
        files[".python-version"]?.trim()?.let{need("python",it)}
    }
    if(candidate.profile==DevProfile.FLUTTER) {
        val lines=files["pubspec.yaml"].orEmpty().lines()
        val start=lines.indexOfFirst{it.trim()=="environment:" && !it.startsWith(' ')}
        if(start>=0) {
            val block=lines.drop(start+1).takeWhile{it.isBlank() || it.startsWith(' ')}
            for((key,tool) in listOf("sdk" to "dart","flutter" to "flutter")) {
                val matches=block.mapNotNull{Regex("^\\s+$key\\s*:\\s*(.+)$").matchEntire(it)?.groupValues?.get(1)}
                if(matches.size>1)unresolved+="Multiple Flutter environment expressions for $tool."
                else matches.singleOrNull()?.let { value -> need(tool,value.substringBefore('#').trim().trim('\'','"')) }
            }
        }
    }
    var required=candidate.required
    if(candidate.profile in setOf(DevProfile.NATIVE,DevProfile.REACT,DevProfile.FLUTTER)) {
        val gradle=files.filterKeys{it.endsWith("build.gradle") || it.endsWith("build.gradle.kts")}
        val sdk=gradle.values.flatMap { source -> Regex("""(?m)^\s*compileSdk(?:Version)?\s*=?\s*(\d{1,2})(?:\s|$)""").findAll(source).map{it.groupValues[1].toInt()}.toList() }.distinct()
        if(sdk.size==1 && sdk.first() in 16..99)required=required.filterNot{it.startsWith("sdk")}.toSet()+("sdk"+sdk.first())
        else unresolved+="compileSdk is indirect, absent or ambiguous; confirm SDK manually."
        val java=gradle.values.flatMap{source -> Regex("""(?:jvmToolchain\(\s*|JavaVersion\.VERSION_)(\d{1,2})""").findAll(source).map{it.groupValues[1].toInt()}.toList()}.distinct()
        if(java.size>1)unresolved+="Multiple Java toolchain levels; select manually."
        val minimum=java.singleOrNull()?.coerceAtLeast(17) ?:17
        need("java",">=$minimum")
        if("javac" in required)need("javac",">=$minimum")
        val wrapperPath=if(candidate.profile==DevProfile.NATIVE)"gradle/wrapper/gradle-wrapper.properties" else "android/gradle/wrapper/gradle-wrapper.properties"
        val distribution=files[wrapperPath]?.let { Regex("gradle-(\\d+(?:\\.\\d+){1,2})-(?:bin|all)\\.zip").findAll(it).map{m->m.groupValues[1]}.distinct().toList().singleOrNull() }
        val wrapper=distribution?.let{RuntimeVersion.parse(it)}
        if(wrapper==null || wrapper<RuntimeVersion(7,3))unresolved+="No supported stable Gradle distribution version found."
        else {
            val support=listOf(17 to RuntimeVersion(7,3),18 to RuntimeVersion(7,5),19 to RuntimeVersion(7,6),20 to RuntimeVersion(8,3),21 to RuntimeVersion(8,5),22 to RuntimeVersion(8,8),23 to RuntimeVersion(8,10),24 to RuntimeVersion(8,14),25 to RuntimeVersion(9,1),26 to RuntimeVersion(9,4),27 to RuntimeVersion(9,8))
            val max=support.last{wrapper>=it.second}.first
            need("java","<"+(max+1));if("javac" in required)need("javac","<"+(max+1))
            required=required+(if(candidate.profile==DevProfile.NATIVE)"wrapper" else "react-wrapper")
        }
    }
    return RuntimeRequirements(candidate.copy(required=required),requirements,unresolved)
}
internal fun runtimeVersionProbe(requirements:RuntimeRequirements):String=buildString {
    appendLine("""for tool in java javac node npm python flutter dart; do
if command -v "${'$'}tool" >/dev/null 2>&1; then
  printf 'ASTRA_RUNTIME:%s\n' "${'$'}tool"
  if [ "${'$'}tool" = java ] || [ "${'$'}tool" = javac ]; then
    if ! output=$("${'$'}tool" -version 2>&1); then continue; fi
  else
    if ! output=$("${'$'}tool" --version 2>&1); then continue; fi
  fi
  printf 'ASTRA_VERSION:%s:%s\n' "${'$'}tool" "$(printf '%s\n' "${'$'}output" | head -1)"
fi
done""")
    requirements.candidate.required.filter{it.matches(Regex("sdk[0-9]{2}"))}.forEach{sdk->
        val number=sdk.removePrefix("sdk")
        appendLine("""if { [ -n "${'$'}ANDROID_HOME" ] && [ -f "${'$'}ANDROID_HOME/platforms/android-$number/android.jar" ]; } || { [ -n "${'$'}ANDROID_SDK_ROOT" ] && [ -f "${'$'}ANDROID_SDK_ROOT/platforms/android-$number/android.jar" ]; }; then printf 'ASTRA_RUNTIME:$sdk\n'; fi""")
    }
    appendLine("""if [ -f gradlew ] && [ -f gradle/wrapper/gradle-wrapper.jar ]; then printf 'ASTRA_RUNTIME:wrapper\n'; fi
if [ -f android/gradlew ] && [ -f android/gradle/wrapper/gradle-wrapper.jar ]; then printf 'ASTRA_RUNTIME:react-wrapper\n'; fi""")
}
internal data class RuntimeObservations(val present:Set<String>,val versions:Map<String,RuntimeVersion>)
internal fun observedRuntimeVersions(output:String):RuntimeObservations {
    val present=runtimePresence(output)+output.lines().mapNotNull { line -> line.removePrefix("ASTRA_RUNTIME:").takeIf{line.startsWith("ASTRA_RUNTIME:") && it.matches(Regex("sdk[0-9]{2}"))} }
    val rows=output.lines().filter{it.startsWith("ASTRA_VERSION:")}.mapNotNull { line->
        val body=line.removePrefix("ASTRA_VERSION:")
        val tool=body.substringBefore(':');if(tool !in setOf("java","javac","node","npm","python","flutter","dart"))return@mapNotNull null
        val value=Regex("(?:^|[^A-Za-z0-9])v?(\\d+\\.\\d+(?:\\.\\d+)?)(?![0-9.]|-[A-Za-z])").find(body.substringAfter(':'))?.groupValues?.get(1)
        val version=value?.let{RuntimeVersion.parse(it)} ?:return@mapNotNull null
        tool to version
    }
    val versions=rows.groupBy{it.first}.mapNotNull{(tool,values)->values.singleOrNull()?.let{tool to it.second}}.toMap()
    return RuntimeObservations(present,versions)
}
internal data class RuntimeCompatibility(val compatible:Boolean,val details:List<String>)
internal fun assessRuntime(requirements:RuntimeRequirements,observed:RuntimeObservations):RuntimeCompatibility {
    val candidate=requirements.candidate
    val warnings=requirements.unresolved.toMutableList()
    val missing=candidate.required-observed.present
    if(missing.isNotEmpty())warnings+="Missing: "+missing.sorted().joinToString()
    val tools=candidate.required.filter{it !in setOf("wrapper","react-wrapper") && !it.startsWith("sdk")}
    tools.forEach { tool ->
        val version=observed.versions[tool]
        if(version==null)warnings+="No parseable $tool version observed."
        else requirements.versions[tool].orEmpty().forEach{constraint->
            if(runtimeVersionMatches(version,constraint)!=true)warnings+="$tool $version does not satisfy $constraint."
        }
    }
    if("java" in tools && "javac" in tools && observed.versions["java"]?.major!=observed.versions["javac"]?.major)warnings+="Java and javac major versions differ."
    return RuntimeCompatibility(warnings.isEmpty(),warnings.ifEmpty{listOf("All detected executable versions, declared supported ranges and required files match. Build compatibility still requires actual build/test.")})
}
