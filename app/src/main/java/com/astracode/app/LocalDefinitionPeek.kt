package com.astracode.app

import java.io.File

internal data class LocalDefinitionLocation(val path:String,val line:Int,val original:String)
internal data class LocalDefinitionPeek(val location:LocalDefinitionLocation,val firstLine:Int,val snippet:String)
internal fun resolveDefinitionPeek(root:File,location:String):LocalDefinitionLocation{
    val cleanRoot=root.canonicalFile
    val targetUri=location.substringBefore('#')
    val line=location.substringAfter('#',"").substringBefore(':').toIntOrNull()
    require(line!=null&&line in 1..1000000){"Invalid source line"}
    val uri=java.net.URI(targetUri)
    require(uri.scheme=="file"&&uri.host==null){"Only local workspace file URIs are supported"}
    val target=File(uri)
    val canonical=target.canonicalFile
    require(canonical!=cleanRoot&&canonical.toPath().startsWith(cleanRoot.toPath())&&target.absoluteFile==canonical&&canonical.isFile){"Definition is outside this workspace or is a linked path"}
    val relative=cleanRoot.toPath().relativize(canonical.toPath()).toString().replace(File.separatorChar,'/')
    com.astracode.app.storage.WorkspaceSafety.validatePath(relative)
    require(isAiWorkspaceTextFile(relative))
    return LocalDefinitionLocation(relative,line,location)
}
internal fun createDefinitionPeek(location:LocalDefinitionLocation,source:String):LocalDefinitionPeek{
    require(source.length<=524288)
    val lines=source.lines()
    require(location.line in 1..lines.size){"Definition line no longer exists in saved source"}
    val first=(location.line-3).coerceAtLeast(1)
    val snippet=lines.drop(first-1).take(7).mapIndexed{index,text->"${first+index} │ "+text.take(480)}.joinToString("\n")
    return LocalDefinitionPeek(location,first,snippet)
}
