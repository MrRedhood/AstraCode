package com.astracode.app

internal data class LocalImportProposal(val path:String,val target:String,val old:String,val updated:String)
internal fun proposeLocalTypeImport(path:String,files:Map<String,String>,name:String):LocalImportProposal {
    require(isJvmProjectSource(path) && name.matches(Regex("[A-Z][A-Za-z0-9_]{0,63}")))
    require(name !in setOf("Any","AnyRef","Unit","Nothing","String","Int","Long","Boolean","Float","Double","Char","Byte","Short","Number","Object","List","Map","Set","Array","Throwable","Exception","Error","Class","System","Math")){"Common platform type needs semantic resolution"}
    val old=requireNotNull(files[path]){"Selected source is not in eligible project snapshot"}
    require(old.length<=LocalStructure.MAX_SOURCE && '\r' !in old)
    val kotlin=path.endsWith(".kt")
    val masked=maskJvmSource(old,kotlin)
    val header=jvmHeader(masked)
    require(header.namespace.isNotBlank()){"Use a named-package source"}
    require(header.imports.none{it.wildcard || (it.alias?:it.qualified.substringAfterLast('.'))==name}){"Wildcard or same-name import requires semantic resolution"}
    val tree=LocalStructure.parse(path,old)
    require(tree.valid && tree.declarations.none{it.name==name}){"Local declaration or unmatched structure is ambiguous"}
    val importLines=header.imports.map{it.line}.toSet()
    val uses=tree.tokens.withIndex().any{(index,token)->
        token.kind=="id"&&token.text==name&&tree.tokens.getOrNull(index-1)?.text !in setOf(".","?.","::") &&
            tree.lineAt(token.start) !in importLines
    }
    require(uses){"No unqualified saved occurrence of the selected type"}
    val allowed=if(kotlin)setOf("class","interface","enum","enum class","annotation class","object","record","typealias")
        else setOf("class","interface","enum","record")
    val candidates=JvmProjectIndex(files).symbols.filter{
        it.name==name&&it.path!=path&&it.namespace.isNotBlank()&&it.namespace!=header.namespace&&
            it.visibility==JvmSymbolVisibility.PUBLIC&&it.kind in allowed
    }
    val target=candidates.singleOrNull()?:error("No unique eligible public project type; use the language server for resolution")
    val lines=old.split('\n').toMutableList()
    val first=lines.indexOfFirst{it.isNotBlank()}
    require(first>=0 && lines[first].trim().matches(Regex("package[ \t]+[A-Za-z_][A-Za-z0-9_]*(?:[.][A-Za-z_][A-Za-z0-9_]*)*[ \t]*;?"))){"Only an unannotated package header is supported"}
    val line="import "+target.qualified+(if(kotlin)"" else ";")
    if(header.imports.isNotEmpty()){
        val importRows=header.imports.map{it.line-1}
        require(importRows.zipWithNext().all{(a,b)->b==a+1} &&
            lines.subList(first+1,importRows.first()).all{it.isBlank()}){"Imports are not one contiguous block following package"}
        lines.add(importRows.last()+1,line)
        val next=LocalStructure.organizeImports(path,lines.joinToString("\n"))
        return LocalImportProposal(path,target.qualified,old,next)
    }
    lines.addAll(first+1,listOf("",line))
    return LocalImportProposal(path,target.qualified,old,lines.joinToString("\n"))
}
