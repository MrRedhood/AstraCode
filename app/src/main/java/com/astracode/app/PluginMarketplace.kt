package com.astracode.app

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.nio.charset.CodingErrorAction

internal data class PluginCatalogEntry(
    val id:String,val version:PluginVersion,val description:String,val url:String,val digest:String
)
internal fun pluginCatalogUrl(raw:String):HttpUrl {
    require(raw.length<=1500 && raw==cleaned(raw))
    val url=raw.toHttpUrl()
    require(url.isHttps && url.port==443 && url.username.isEmpty() && url.password.isEmpty() &&
        url.fragment==null && url.query==null) { "Use a public HTTPS URL without credentials, query or fragment." }
    if(':' in url.host || url.host.all { it.isDigit() || it=='.' })
        require(publicAddress(java.net.InetAddress.getByName(url.host))) { "Use a public catalog host." }
    return url
}

@Suppress("UNCHECKED_CAST")
internal fun parsePluginCatalog(raw:String,origin:HttpUrl):List<PluginCatalogEntry> {
    val root=ContractJson(raw).parse() as? Map<String,Any?> ?: error("Expected plugin catalog object.")
    require(root.keys==setOf("format","entries") && root["format"]=="astra-marketplace-1")
    val entries=root["entries"] as? List<*> ?: error("Expected catalog entries.")
    require(entries.size<=100)
    val parsed=entries.map { item ->
        val row=item as? Map<String,Any?> ?: error("Expected catalog entry.")
        require(row.keys==setOf("id","version","description","manifestUrl","sha256"))
        fun string(key:String)=row[key] as? String ?: error("Catalog field must be text.")
        val id=string("id");val description=string("description")
        require(id.matches(Regex("[a-z][a-z0-9_]{0,14}")) && description.length in 1..180 && description.none{it.isISOControl()} &&
            cleaned(description)==description)
        val url=pluginCatalogUrl(string("manifestUrl"))
        require(url.host==origin.host) { "Catalog manifest links must remain on the explicitly selected host." }
        val digest=string("sha256");require(digest.matches(Regex("[a-f0-9]{64}")))
        PluginCatalogEntry(id,PluginVersion.parse(string("version")),description,url.toString(),digest)
    }
    require(parsed.map { it.id to it.version }.distinct().size==parsed.size) { "Duplicate catalog package/version." }
    return parsed.sortedWith(compareBy<PluginCatalogEntry> { it.id }.thenByDescending { it.version })
}

internal fun verifyCatalogPackage(entry:PluginCatalogEntry,bytes:ByteArray):AstraPluginPackage {
    require(bytes.size in 1..20000 && contentId(bytes)==entry.digest) { "Downloaded manifest does not match the catalog checksum." }
    val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    val pkg=AstraPluginPackage.decode(text)
    require(pkg.id==entry.id && pkg.version==entry.version) { "Manifest identity/version does not match the catalog entry." }
    return pkg
}
internal fun fetchPluginCatalogBytes(url:HttpUrl,max:Int):ByteArray {
    require(max in 1..262144 && url==pluginCatalogUrl(url.toString()))
    return webClient.newCall(Request.Builder().url(url).get().header("Accept","application/json").build()).execute().use { response ->
        check(response.isSuccessful) { "Catalog request failed: HTTP "+response.code }
        val bytes=response.peekBody(max.toLong()+1).bytes()
        require(bytes.size in 1..max) { "Catalog response exceeds size limit." }
        bytes
    }
}
internal fun bundledPluginPackages():List<AstraPluginPackage> = listOf(
    pluginSdkSample(),
    AstraPluginPackage("local_finder",PluginVersion(1,0,0),"Find literal text in the current project",emptyMap(),listOf(
        CustomToolDefinition("find","Search files for literal text",listOf(CustomParameter("text",CustomParameterType.STRING)),ChatTool.FIND,"{{text}}"))),
    AstraPluginPackage("local_notes",PluginVersion(1,0,0),"Create a reviewed project note from supplied text",emptyMap(),listOf(
        CustomToolDefinition("create","Create a user-approved note",listOf(CustomParameter("path",CustomParameterType.STRING),
            CustomParameter("text",CustomParameterType.STRING)),ChatTool.CREATE,"{{path}}","{{text}}")))
)
