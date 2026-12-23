package com.astracode.app

private val migrationFixedVersion=Regex("[A-Za-z0-9][A-Za-z0-9_.+-]{0,89}")
private fun validMigratedVersion(value:String)=value.matches(migrationFixedVersion) && !value.endsWith(".+") &&
    !value.contains("SNAPSHOT",true) && !value.startsWith("latest.",true)
private data class SourceLine(val offset:Int,val text:String)
private fun migrationLines(source:String):List<SourceLine> {
    var offset=0
    return source.split('\n').map { raw ->
        SourceLine(offset,raw.trimEnd('\r')).also { offset+=raw.length+1 }
    }
}
internal fun previewCatalogVersionMigration(path:String,source:String,key:String,version:String):Revision {
    require(path.endsWith(".toml") && key.matches(Regex("[A-Za-z0-9_-]{1,80}")) && validMigratedVersion(version))
    val lines=migrationLines(source)
    val section=Regex("""^\s*\[([A-Za-z0-9_.-]+)]\s*(?:#.*)?$""")
    val headers=lines.mapIndexedNotNull{index,line->section.matchEntire(line.text)?.let{index to it.groupValues[1]}}
    val start=headers.singleOrNull{it.second=="versions"}?.first ?:error("Need one literal [versions] section.")
    val end=headers.firstOrNull{it.first>start}?.first ?:lines.size
    val keyPrefix=Regex("^\\s*"+Regex.escape(key)+"\\s*=")
    val candidates=lines.subList(start+1,end).filter{keyPrefix.containsMatchIn(it.text)}
    require(candidates.size==1) { "Catalog key missing or ambiguous." }
    val line=candidates.single()
    val match=Regex("""^\s*[A-Za-z0-9_-]+\s*=\s*(["'])([A-Za-z0-9_.+-]+)\1\s*(?:#.*)?$""").matchEntire(line.text)
        ?:error("Dynamic or inline-table catalog version requires manual migration.")
    val group=requireNotNull(match.groups[2]);require(validMigratedVersion(group.value) && group.value!=version)
    return Revision(path,source,source.replaceRange(line.offset+group.range.first,line.offset+group.range.last+1,version))
}
private val wrapperUrl=Regex("""https(?:\\)?://services\.gradle\.org/distributions/gradle-(\d+(?:\.\d+){1,3})-(bin|all)\.zip""")
private val stableGradleVersion=Regex("\\d+(?:\\.\\d+){1,3}")
internal fun officialWrapperType(source:String):String {
    val rows=migrationLines(source).filter{Regex("^\\s*distributionUrl\\s*=").containsMatchIn(it.text)}
    require(rows.size==1)
    val value=rows.single().text.substringAfter('=').trim()
    return wrapperUrl.matchEntire(value)?.groupValues?.get(2) ?:error("Use an existing official pinned Gradle Wrapper distribution.")
}
internal fun wrapperChecksumEndpoint(version:String,type:String):String {
    require(version.matches(stableGradleVersion) && type in setOf("bin","all"))
    return "https://downloads.gradle.org/distributions/gradle-$version-$type.zip.sha256"
}
internal fun previewWrapperDistributionMigration(source:String,version:String,sha256:String):Revision {
    val type=officialWrapperType(source)
    require(version.matches(stableGradleVersion) && sha256.matches(Regex("[a-fA-F0-9]{64}")))
    val lines=migrationLines(source)
    val url=lines.single{Regex("^\\s*distributionUrl\\s*=").containsMatchIn(it.text)}
    val match=Regex("""^\s*distributionUrl\s*=\s*(\S+)\s*$""").matchEntire(url.text) ?:error("Unsupported URL property.")
    val old=requireNotNull(match.groups[1])
    val distribution="https\\://services.gradle.org/distributions/gradle-$version-$type.zip"
    val checksum=sha256.lowercase()
    val checksumLines=lines.filter{Regex("^\\s*distributionSha256Sum\\s*=").containsMatchIn(it.text)}
    require(checksumLines.size<=1)
    val edits=mutableListOf(Triple(url.offset+old.range.first,url.offset+old.range.last+1,distribution))
    checksumLines.singleOrNull()?.let { row ->
        val check=Regex("""^\s*distributionSha256Sum\s*=\s*([a-fA-F0-9]{64})\s*$""").matchEntire(row.text)
            ?:error("Malformed existing distribution checksum.")
        val value=requireNotNull(check.groups[1])
        edits+=Triple(row.offset+value.range.first,row.offset+value.range.last+1,checksum)
    }
    val revised=StringBuilder(source)
    edits.sortedByDescending{it.first}.forEach{revised.replace(it.first,it.second,it.third)}
    if(checksumLines.isEmpty()) {
        val newline=if("\r\n" in source)"\r\n" else "\n"
        if(!revised.endsWith("\n"))revised.append(newline)
        revised.append("distributionSha256Sum=").append(checksum).append(newline)
    }
    require(source!=revised.toString()) { "Wrapper distribution and checksum already match." }
    return Revision("gradle/wrapper/gradle-wrapper.properties",source,revised.toString())
}
