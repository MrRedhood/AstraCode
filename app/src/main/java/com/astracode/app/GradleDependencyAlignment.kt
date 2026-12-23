package com.astracode.app

private data class GradleToken(val contents: String, val offset: Int, val end: Int, val quoted: Boolean = false)
internal data class GradleLiteralUse(
    val path: String, val artifact: String, val version: String, val versionStart: Int, val versionEnd: Int,
)
private val gradleConfiguration = Regex(
    "(?:implementation|api|compileOnly|runtimeOnly|classpath|kapt|ksp|annotationProcessor|" +
        "[A-Za-z][A-Za-z0-9_]*(?:Implementation|Api|CompileOnly|RuntimeOnly|AnnotationProcessor))"
)
private val gradleArtifact = Regex("[a-zA-Z0-9_.-]+:[a-zA-Z0-9_.-]+")
private val fixedVersion = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,89}")

private fun gradleTokens(source: String): List<GradleToken> = buildList {
    var i = 0
    while (i < source.length) {
        val c = source[i]
        when {
            c.isWhitespace() -> i++
            source.startsWith("//", i) -> {
                i = source.indexOf('\n', i + 2).takeIf { it >= 0 } ?: source.length
            }
            source.startsWith("/*", i) -> {
                var depth = 1
                i += 2
                while (i < source.length && depth > 0) {
                    when {
                        source.startsWith("/*", i) -> { depth++; i += 2 }
                        source.startsWith("*/", i) -> { depth--; i += 2 }
                        else -> i++
                    }
                }
            }
            source.startsWith("$/", i) -> {
                val start = i
                val end = source.indexOf("/$", i + 2)
                i = if (end >= 0) end + 2 else source.length
                add(GradleToken("", start, i))
            }
            c == '/' && lastOrNull()?.contents in setOf("=", "~", "(", "[", ",", "return") -> {
                val start = i++
                while (i < source.length && source[i] != '/') {
                    if (source[i] == '\\' && i + 1 < source.length) i += 2 else i++
                }
                if (i < source.length) i++
                add(GradleToken("", start, i))
            }
            c == '\'' || c == '"' -> {
                val start = i
                val marker = c.toString().repeat(3)
                if (source.startsWith(marker, i)) {
                    val end = source.indexOf(marker, i + 3)
                    i = if (end >= 0) end + 3 else source.length
                    add(GradleToken("", start, i))
                    continue
                }
                var escaped = false
                i++
                while (i < source.length && source[i] != c && source[i] != '\n') {
                    if (source[i] == '\\') {
                        escaped = true
                        i += if (i + 1 < source.length) 2 else 1
                    } else i++
                }
                if (i < source.length && source[i] == c && !escaped) {
                    add(GradleToken(source.substring(start + 1, i), start, i + 1, quoted = true))
                } else add(GradleToken("", start, i))
                if (i < source.length && source[i] == c) i++
            }
            c == '_' || c.isLetter() -> {
                val start = i++
                while (i < source.length && (source[i] == '_' || source[i].isLetterOrDigit())) i++
                add(GradleToken(source.substring(start, i), start, i))
            }
            else -> { add(GradleToken(c.toString(), i, i + 1)); i++ }
        }
        require(size <= 40_000) { "Gradle script exceeds literal dependency analysis limit" }
    }
}

internal fun gradleLiteralUses(path: String, source: String): List<GradleLiteralUse> {
    if (!path.endsWith(".gradle") && !path.endsWith(".gradle.kts")) return emptyList()
    val tokens = gradleTokens(source)
    var depth = 0
    var dependencyDepth = 0
    return buildList {
        tokens.forEachIndexed { index, token ->
            if (token.quoted) return@forEachIndexed
            when (token.contents) {
                "{" -> {
                    depth++
                    val preceding = tokens.getOrNull(index - 1)
                    if (dependencyDepth == 0 && preceding != null && preceding.contents == "dependencies" && !preceding.quoted) dependencyDepth = depth
                }
                "}" -> {
                    if (depth == dependencyDepth) dependencyDepth = 0
                    depth = (depth - 1).coerceAtLeast(0)
                }
                else -> {
                    if (dependencyDepth == 0 || !gradleConfiguration.matches(token.contents) ||
                        tokens.getOrNull(index - 1)?.contents == "."
                    ) return@forEachIndexed
                    val startsCall = tokens.getOrNull(index + 1)?.let { it.contents == "(" && !it.quoted } == true
                    val literal = tokens.getOrNull(index + if (startsCall) 2 else 1)?.takeIf { it.quoted }
                        ?: return@forEachIndexed
                    if (startsCall) {
                        val close = tokens.getOrNull(index + 3)
                        if (close == null || close.contents != ")" || close.quoted) return@forEachIndexed
                    } else if (source.substring(token.end, literal.offset).any { it != ' ' && it != '\t' }) return@forEachIndexed
                    val match = coordinate.matchEntire(literal.contents) ?: return@forEachIndexed
                    val version = match.groups[2] ?: return@forEachIndexed
                    add(GradleLiteralUse(path, match.groupValues[1], version.value,
                        literal.offset + 1 + version.range.first, literal.offset + 2 + version.range.last))
                }
            }
        }
    }
}

internal fun alignGradleLiteralVersions(
    files: Map<String, String>, target: String, version: String,
): List<Revision> {
    val artifact = coordinate.matchEntire(target)?.groupValues?.get(1) ?: target
    require(gradleArtifact.matches(artifact) && fixedVersion.matches(version) &&
        !version.contains("SNAPSHOT", ignoreCase = true) && !version.startsWith("latest.", ignoreCase = true)
    ) { "Enter group:artifact and a fixed version" }
    val uses = files.flatMap { (path, source) -> gradleLiteralUses(path, source) }.filter { it.artifact == artifact }
    require(uses.map { it.version }.distinct().size > 1) { "No mixed literal versions found for $artifact in supported Gradle calls" }
    val changed = uses.filter { it.version != version }.groupBy(GradleLiteralUse::path)
    require(changed.size <= 12) { "Review conflict changes in groups of 12 scripts or fewer" }
    return changed.entries.sortedBy { it.key }.map { (path, entries) ->
        val old = files.getValue(path)
        val updated = StringBuilder(old)
        entries.sortedByDescending(GradleLiteralUse::versionStart).forEach { use ->
            updated.replace(use.versionStart, use.versionEnd, version)
        }
        Revision(path, old, updated.toString())
    }
}


private data class SdkLiteral(val name: String, val value: Int, val start: Int, val end: Int)

/** Only direct literal Android SDK declarations are safe to migrate without evaluating Gradle. */
internal fun previewAndroidSdkMigration(path: String, source: String, compile: Int, target: Int): Revision {
    require(path.endsWith(".gradle") || path.endsWith(".gradle.kts")) { "Use a Gradle build script." }
    require(compile in 1..100 && target in 1..compile) { "Choose positive SDK levels; target must not exceed compile SDK." }
    val tokens = gradleTokens(source)
    var depth = 0
    var android = 0
    var config = 0
    val values = mutableMapOf<String,SdkLiteral>()
    val keys = mapOf("compileSdk" to "compile", "compileSdkVersion" to "compile",
        "targetSdk" to "target", "targetSdkVersion" to "target", "minSdk" to "min", "minSdkVersion" to "min")
    fun literal(index: Int, name: String): SdkLiteral {
        val first = tokens[index]
        var next = index + 1
        var call = false
        when (tokens.getOrNull(next)?.contents) {
            "=" -> { require(tokens[next].quoted.not()); next++ }
            "(" -> { require(tokens[next].quoted.not()); next++; call = true }
            else -> {
                val value = tokens.getOrNull(next) ?: error("Missing literal SDK declaration.")
                require(source.substring(first.end,value.offset).all { it == ' ' || it == '\t' }) { "Unsupported SDK declaration." }
            }
        }
        val start = tokens.getOrNull(next) ?: error("Missing literal SDK number.")
        require(!start.quoted && start.contents.matches(Regex("[0-9]"))) { "SDK declarations must be plain numeric literals." }
        var end = start.end
        next++
        while (next < tokens.size) {
            val digit = tokens[next]
            if (digit.offset != end || digit.quoted || !digit.contents.matches(Regex("[0-9]"))) break
            end = digit.end
            next++
        }
        val number = source.substring(start.offset,end).toIntOrNull() ?: error("Invalid SDK level.")
        require(number in 1..100)
        var statementEnd = end
        if (call) {
            val close = tokens.getOrNull(next) ?: error("Unclosed SDK declaration.")
            require(close.contents == ")" && !close.quoted) { "Unsupported SDK expression." }
            statementEnd = close.end
            next++
        }
        val following = tokens.getOrNull(next)
        require(following == null || following.contents == ";" || following.contents == "}" ||
            (source.substring(statementEnd,following.offset).contains('\n') &&
                !following.quoted && following.contents in setOf("namespace","defaultConfig","buildTypes","compileOptions",
                    "kotlinOptions","buildFeatures","productFlavors","flavorDimensions","packaging","sourceSets","lint","ndkVersion",
                    "compileSdk","compileSdkVersion","minSdk","minSdkVersion","targetSdk","targetSdkVersion",
                    "applicationId","applicationIdSuffix","versionCode","versionName","versionNameSuffix","testInstrumentationRunner",
                    "manifestPlaceholders","vectorDrawables","resValue","buildConfigField","ndk","multiDexEnabled"))) { "Refusing to change a computed SDK level." }
        return SdkLiteral(name,number,start.offset,end)
    }
    tokens.forEachIndexed { index, token ->
        if (token.quoted) return@forEachIndexed
        val preceding = tokens.getOrNull(index - 1)
        when (token.contents) {
            "{" -> {
                depth++
                if (android == 0 && depth == 1 && preceding != null && preceding.contents == "android" && !preceding.quoted) android = depth
                else if (android != 0 && config == 0 && depth == android + 1 &&
                    preceding != null && preceding.contents == "defaultConfig" && !preceding.quoted) config = depth
            }
            "}" -> {
                if (depth == config) config = 0
                if (depth == android) android = 0
                depth = (depth - 1).coerceAtLeast(0)
            }
            else -> {
                val name = keys[token.contents] ?: return@forEachIndexed
                if (preceding?.contents == "." || android == 0 ||
                    (name == "compile" && depth != android) || (name != "compile" && (config == 0 || depth != config))) return@forEachIndexed
                require(name !in values) { "Multiple $name SDK declarations; review manually." }
                values[name] = literal(index,name)
            }
        }
    }
    val oldCompile = requireNotNull(values["compile"]) { "No supported literal compile SDK declaration." }
    val oldTarget = requireNotNull(values["target"]) { "No supported literal target SDK declaration." }
    val min = requireNotNull(values["min"]) { "No supported literal min SDK declaration; check compatibility manually." }
    require(target >= min.value && target >= oldTarget.value && compile >= oldCompile.value) { "This migration does not lower existing SDK levels." }
    val revised = StringBuilder(source)
    listOf(oldCompile to compile,oldTarget to target).filter { (old,new) -> old.value != new }
        .sortedByDescending { it.first.start }.forEach { (old,new) -> revised.replace(old.start,old.end,new.toString()) }
    require(revised.toString() != source) { "SDK levels already match." }
    return Revision(path,source,revised.toString())
}


/** Insert one reviewed strict constraint for an observed transitive conflict, not a guessed version. */
internal fun previewGradleResolutionConstraint(path:String,source:String,configuration:String,artifact:String,version:String):Revision {
    require(path.endsWith(".gradle") || path.endsWith(".gradle.kts"))
    require(artifact.length<=201 && gradleArtifact.matches(artifact) && version.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.+-]{0,89}")) && !version.endsWith(".+") &&
        !version.contains("SNAPSHOT",true) && !version.startsWith("latest.",true))
    require(configuration.matches(Regex("(?:implementation|api|compileOnly|runtimeOnly|[A-Za-z][A-Za-z0-9_]*(?:Implementation|Api|CompileOnly|RuntimeOnly))")))
    val tokens=gradleTokens(source)
    require(tokens.none{it.quoted && (it.contents==artifact || it.contents.startsWith("$artifact:"))}) {
        "This artifact already appears in the build script. Use direct alignment or review its current policy manually."
    }
    var depth=0;var inDependencies=false;var candidates=0;var closing:Int?=null
    tokens.forEachIndexed { index,token ->
        if(token.quoted)return@forEachIndexed
        when(token.contents) {
            "{" -> {
                depth++
                if(depth==1 && tokens.getOrNull(index-1)?.let { it.contents=="dependencies" && !it.quoted }==true) {
                    candidates++;inDependencies=true
                }
            }
            "}" -> {
                require(depth>0) { "Unbalanced Gradle blocks." }
                if(depth==1 && inDependencies) {closing=token.offset;inDependencies=false}
                depth--
            }
        }
    }
    require(depth==0 && candidates==1 && closing!=null) { "Need exactly one balanced top-level dependencies block." }
    val at=requireNotNull(closing)
    val block="\n    constraints {\n        add(\"$configuration\", \"$artifact:$version\") {\n            version { strictly(\"$version\") }\n            because(\"Reviewed dependency alignment in AstraCode\")\n        }\n    }\n"
    return Revision(path,source,source.substring(0,at)+block+source.substring(at))
}


private data class LiteralPluginVersion(val id:String,val version:String,val start:Int,val end:Int)
private fun migrationVersion(value:String)=value.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.+-]{0,89}")) &&
    !value.endsWith(".+") && !value.contains("SNAPSHOT",true) && !value.startsWith("latest.",true)

/** Only literal plugin ids and literal versions in recognized plugins blocks. */
private fun literalPluginVersions(source:String,target:String):List<LiteralPluginVersion> {
    val tokens=gradleTokens(source)
    var depth=0;var management=0;var plugins=0
    return buildList {
        tokens.forEachIndexed { index,token ->
            if(token.quoted)return@forEachIndexed
            when(token.contents) {
                "{" -> {
                    depth++
                    val before=tokens.getOrNull(index-1)
                    if(depth==1 && before!=null && before.contents=="pluginManagement" && !before.quoted)management=depth
                    if((depth==1 || management==1 && depth==2) && before!=null && before.contents=="plugins" && !before.quoted)plugins=depth
                }
                "}" -> { require(depth>0);if(depth==plugins)plugins=0;if(depth==management)management=0;depth-- }
                else -> {
                    if(plugins==0 || depth!=plugins || token.contents !in setOf("id","kotlin") || tokens.getOrNull(index-1)?.contents==".")return@forEachIndexed
                    var next=index+1
                    val call=tokens.getOrNull(next)?.let{it.contents=="(" && !it.quoted}==true
                    if(call)next++
                    val id=tokens.getOrNull(next)?.takeIf{it.quoted} ?:return@forEachIndexed
                    val plugin=if(token.contents=="kotlin")"org.jetbrains.kotlin."+id.contents else id.contents
                    if(plugin!=target)return@forEachIndexed
                    next++
                    if(call) {
                        val close=tokens.getOrNull(next)
                        require(close!=null && close.contents==")" && !close.quoted)
                        next++
                    }
                    if(tokens.getOrNull(next)?.contents==".")next++
                    if(tokens.getOrNull(next)?.contents!="version")return@forEachIndexed // inherits version
                    next++
                    val versionCall=tokens.getOrNull(next)?.let{it.contents=="(" && !it.quoted}==true
                    if(versionCall)next++
                    val literal=tokens.getOrNull(next)?.takeIf{it.quoted && migrationVersion(it.contents)}
                        ?:error("Unsupported computed or non-fixed version for $target.")
                    next++
                    if(versionCall) {
                        val close=tokens.getOrNull(next)
                        require(close!=null && close.contents==")" && !close.quoted)
                        next++
                    }
                    val following=tokens.getOrNull(next)
                    require(following==null || following.contents in setOf("apply",";","}","id","kotlin","alias") ||
                        following.contents=="." && tokens.getOrNull(next+1)?.contents=="apply") {
                        "Unsupported plugin version expression."
                    }
                    add(LiteralPluginVersion(plugin,literal.contents,literal.offset+1,literal.end-1))
                }
            }
        }
        require(depth==0)
    }
}
internal fun previewGradlePluginMigration(files:Map<String,String>,pluginId:String,targetVersion:String):List<Revision> {
    require(pluginId.matches(Regex("[A-Za-z0-9_.-]{1,160}")) && migrationVersion(targetVersion))
    val changes=files.entries.filter { it.key.endsWith(".gradle") || it.key.endsWith(".gradle.kts") }.mapNotNull { (path,source)->
        val uses=literalPluginVersions(source,pluginId).filter{it.version!=targetVersion}
        if(uses.isEmpty())null else {
            val revised=StringBuilder(source)
            uses.sortedByDescending{it.start}.forEach{revised.replace(it.start,it.end,targetVersion)}
            Revision(path,source,revised.toString())
        }
    }
    require(changes.size in 1..12) { "No supported changed literal plugin versions, or more than 12 scripts. Use a catalog migration or review manually." }
    return changes
}
