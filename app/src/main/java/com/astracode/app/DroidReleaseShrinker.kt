package com.astracode.app

/**
 * Narrow, deterministic opt-in for ordinary Android application Kotlin DSL release blocks.
 * Never executes a Gradle script, inserts arbitrary code or changes an existing APK.
 * Only explicitly present literal flag assignments and an existing standard rules file
 * are recognized; dynamic configuration must be handled manually.
 */
internal fun droidShrinkRelease(source:String):String{
    require(source.length in 1..65536 && source==cleaned(source) &&
        '\r' !in source && !source.contains("/*") && !source.contains("\"\"\"") &&
        '$' !in source && '\\' !in source && '\'' !in source){"Unsupported Gradle syntax; use the editor"}
    val lines=source.split('\n')
    val stack=mutableListOf<String>()
    val enabled=linkedMapOf<String,Int>()
    var application=0;var androids=0;var buildTypes=0;var release=0;var rules=0
    val flags=setOf("isMinifyEnabled","isShrinkResources")
    val target=listOf("android","buildTypes","release")
    val assignment=Regex("""(isMinifyEnabled|isShrinkResources)\s*=\s*(true|false)""")
    val plugin=Regex("""id\("com\.android\.application"\)(?:\s+version\s+"[0-9A-Za-z._-]+")?""")
    val ruleCall=Regex("""proguardFiles\(\s*getDefaultProguardFile\("proguard-android-optimize\.txt"\)\s*,\s*"proguard-rules\.pro"\s*\)""")
    for((i,raw) in lines.withIndex()){
        // Remove only ordinary double-quoted strings and end-of-line comments from brace counting.
        // Refuse nontrivial brace layouts rather than trying to parse arbitrary Kotlin scripts.
        var quoted=false;var comment=raw.length
        val structural=StringBuilder()
        for((j,ch) in raw.withIndex()){
            if(!quoted && ch=='/' && raw.getOrNull(j+1)=='/'){comment=j;break}
            if(ch=='"'){quoted=!quoted;structural.append(' ')}
            else structural.append(if(quoted)' ' else ch)
        }
        require(!quoted){"Unsupported multiline string"}
        val line=raw.substring(0,comment).trim()
        val structure=structural.toString().trim()
        if(stack==listOf("plugins")&&plugin.matches(line))application++
        val match=assignment.matchEntire(line)
        // A setter, assignment in another build type, or ambiguous duplicate is not safe to rewrite.
        if(flags.any{structure.contains(it)} || structure.contains("minifyEnabled",true) || structure.contains("shrinkResources",true)){
            require(stack==target&&match!=null){"Ambiguous shrink configuration; edit manually"}
            val key=match.groupValues[1]
            require(enabled.put(key,i)==null){"Duplicate release setting"}
        }
        if(stack==target&&ruleCall.matches(line))rules++
        if(stack==target)require(line.isEmpty()||line=="}"||match!=null||ruleCall.matches(line)){"Complex release configuration; use the editor"}
        if(structure.endsWith("{")){
            require(structure.count{it=='{'}==1&&'}' !in structure){"Unsupported mixed brace layout"}
            val name=when(line){
                "android {"->"android"
                "buildTypes {"->"buildTypes"
                "release {","getByName(\"release\") {"->"release"
                "plugins {"->"plugins"
                else->"other"
            }
            when{
                stack.isEmpty()&&name=="android"->androids++
                stack==listOf("android")&&name=="buildTypes"->buildTypes++
                stack==listOf("android","buildTypes")&&name=="release"->release++
            }
            stack.add(name)
        }else if(structure=="}"){
            require(stack.isNotEmpty()){"Unbalanced Gradle blocks"}
            stack.removeAt(stack.lastIndex)
        }else require('{' !in structure&&'}' !in structure){"Unsupported mixed brace layout"}
    }
    require(stack.isEmpty()&&application==1&&androids==1&&buildTypes==1&&release==1&&rules==1&&enabled.keys==flags){"Choose an Android application Kotlin DSL with one explicit release block, literal flags and standard optimized ProGuard rules"}
    return lines.mapIndexed{i,line->
        if(i in enabled.values)Regex("""^(\s*(?:isMinifyEnabled|isShrinkResources)\s*=\s*)false(?=\s*(?://.*)?$)""").replace(line){"${it.groupValues[1]}true"} else line
    }.joinToString("\n")
}
internal fun droidArtifactSizeComparison(before:Long,after:Long):String{
    require(before>0&&after>0)
    val delta=after-before
    return "Selected artifact bytes: $before → $after ("+
        when{delta<0->"${-delta} fewer";delta>0->"$delta more";else->"unchanged"}+")."
}
