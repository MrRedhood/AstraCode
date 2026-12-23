package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit

internal data class FigmaSelection(val file:String,val node:String) {
    init {
        require(file.matches(Regex("[A-Za-z0-9_-]{5,100}")) && node.matches(Regex("[0-9]{1,12}:[0-9]{1,12}"))) { "Enter a Figma file key and node ID." }
    }
    fun endpoint(image:Boolean):HttpUrl {
        val path=if(image)"/v1/images/$file" else "/v1/files/$file/nodes"
        return ("https://api.figma.com"+path).toHttpUrl().newBuilder().addQueryParameter("ids",node)
            .apply { if(image){addQueryParameter("format","png");addQueryParameter("scale","1")} else addQueryParameter("depth","4") }.build()
    }
}
internal fun figmaSelection(rawFile:String,rawNode:String):FigmaSelection {
    val input=rawFile.trim()
    if(!input.startsWith("https://"))return FigmaSelection(input,rawNode.trim().replace('-',':'))
    val url=input.toHttpUrl()
    require(url.host in setOf("www.figma.com","figma.com") && url.port==443 && url.username.isEmpty() && url.password.isEmpty())
    val segments=url.pathSegments
    require(segments.size>=2 && segments[0] in setOf("design","file","proto"))
    val node=rawNode.trim().ifBlank{url.queryParameter("node-id").orEmpty()}
    return FigmaSelection(segments[1],node.replace('-',':'))
}
internal fun figmaAssetAddress(raw:String):HttpUrl {
    require(raw.length in 10..3000 && raw.none(Char::isISOControl))
    val url=raw.toHttpUrl()
    require(url.isHttps && url.port==443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment==null)
    require('.' in url.host && ':' !in url.host && !url.host.all{it.isDigit() || it=='.'} && url.host!="localhost")
    return url
}

internal data class FigmaLayer(val id:String,val type:String,val title:String,val text:String,val width:Int?,val height:Int?)
internal data class FigmaDesign(val root:FigmaLayer,val layers:List<FigmaLayer>,val omitted:Int) {
    fun labels():List<CanvasItem> = layers.filter{it.type=="TEXT" && it.text.isNotBlank()}.take(40)
        .mapIndexed { i,layer -> CanvasItem(i+1,CanvasKind.TEXT,layer.text.take(120)) }
}
private fun figmaSafe(value:Any?,limit:Int):String {
    val text=cleaned((value as? String).orEmpty()).filterNot(Char::isISOControl).take(limit)
    return if(ExternalInstructionGuard.detect(text).isEmpty())text else "[External instructions omitted]"
}
private fun figmaObject(raw:String):Map<*,*> = ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid Figma response.")
internal fun parseFigmaDesign(selection:FigmaSelection,raw:String):FigmaDesign {
    val response=figmaObject(raw)
    val nodes=response["nodes"] as? Map<*,*> ?:error("Figma nodes missing.")
    val entry=nodes[selection.node] as? Map<*,*> ?:error("Selected Figma node not found or inaccessible.")
    val document=entry["document"] as? Map<*,*> ?:error("No design document returned.")
    require(document["id"]==selection.node)
    val rows=mutableListOf<FigmaLayer>();val seen=mutableSetOf<String>();var omitted=0
    fun visit(node:Map<*,*>,depth:Int) {
        if(depth>12 || rows.size>=200){omitted++;return}
        if(node["visible"]==false)return
        val id=node["id"] as? String ?:error("Figma node ID missing.")
        require(id.length<=120 && seen.add(id) && id.none(Char::isISOControl))
        val kind=figmaSafe(node["type"],40)
        require(kind.matches(Regex("[A-Z_]{1,40}")))
        val bounds=node["absoluteBoundingBox"] as? Map<*,*>
        fun dimension(key:String)=(bounds?.get(key) as? BigDecimal)?.takeIf{it>=BigDecimal.ZERO && it<=BigDecimal(100000)}?.toInt()
        rows+=FigmaLayer(id,kind,figmaSafe(node["name"],100),
            if(kind=="TEXT")figmaSafe(node["characters"],300) else "",dimension("width"),dimension("height"))
        (node["children"] as? List<*>)?.forEach { child -> visit(child as? Map<*,*> ?:error("Malformed Figma child."),depth+1) }
    }
    visit(document,0)
    return FigmaDesign(rows.first(),rows,omitted)
}
internal fun parseFigmaAsset(selection:FigmaSelection,raw:String):HttpUrl {
    val obj=figmaObject(raw)
    require(obj["err"]==null) { "Figma did not render the selected node." }
    val images=obj["images"] as? Map<*,*> ?:error("Figma rendered image missing.")
    return figmaAssetAddress(images[selection.node] as? String ?:error("Selected Figma image was not rendered."))
}
private const val FIGMA_JSON_LIMIT=524288
private const val FIGMA_IMAGE_LIMIT=8*1024*1024
internal fun interface FigmaTransport { suspend fun get(url:HttpUrl,token:String?,maxBytes:Int):ByteArray }
internal val figmaTransport=FigmaTransport { url,token,maxBytes ->
    require(token==null || (url.host=="api.figma.com" && token.length in 1..4096 && token.all{it in '!'..'~'}))
    val request=Request.Builder().url(url).get().apply{
        if(token!=null)header("X-Figma-Token",token).header("Accept","application/json")
        else header("Accept","image/png")
    }.build()
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(45,TimeUnit.SECONDS).build().newCall(request)
    cancellableProviderRequest(call::cancel) {
        call.execute().use { response ->
            require(response.isSuccessful) { "Figma request returned HTTP "+response.code+". No automatic retry." }
            val body=requireNotNull(response.body);val source=body.source()
            require(!source.request(maxBytes.toLong()+1)) { "Figma response exceeds local byte limit." }
            source.readByteArray()
        }
    }
}
private fun figmaUtf8(bytes:ByteArray)=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
internal class FigmaImporter(private val transport:FigmaTransport=figmaTransport) {
    suspend fun design(selection:FigmaSelection,token:String):FigmaDesign {
        require(token.isNotBlank())
        return parseFigmaDesign(selection,figmaUtf8(transport.get(selection.endpoint(false),token,FIGMA_JSON_LIMIT)))
    }
    suspend fun renderedAddress(selection:FigmaSelection,token:String):HttpUrl {
        require(token.isNotBlank())
        return parseFigmaAsset(selection,figmaUtf8(transport.get(selection.endpoint(true),token,FIGMA_JSON_LIMIT)))
    }
    suspend fun image(address:HttpUrl):ByteArray {
        val exact=figmaAssetAddress(address.toString())
        val bytes=transport.get(exact,null,FIGMA_IMAGE_LIMIT)
        requireFigmaPng(bytes)
        return bytes
    }
}
internal fun requireFigmaPng(bytes:ByteArray) {
    require(bytes.size in 45..FIGMA_IMAGE_LIMIT)
    require(bytes.take(8)==listOf(137,80,78,71,13,10,26,10).map{it.toByte()})
    val buffer=ByteBuffer.wrap(bytes)
    require(buffer.getInt(8)==13 && buffer.getInt(12)==0x49484452)
    val w=buffer.getInt(16);val h=buffer.getInt(20)
    require(w in 1..16000 && h in 1..16000 && w.toLong()*h<=32_000_000)
    var pos=8;var foundEnd=false;var foundData=false
    while(pos<=bytes.size-12) {
        val length=buffer.getInt(pos);require(length>=0 && length.toLong()+pos+12<=bytes.size)
        val type=buffer.getInt(pos+4)
        val crc=java.util.zip.CRC32().apply{update(bytes,pos+4,length+4)}
        require(crc.value==(buffer.getInt(pos+8+length).toLong() and 0xffffffffL))
        if(type==0x49444154)foundData=true
        if(type==0x49454e44){require(length==0 && pos+12==bytes.size);foundEnd=true;break}
        pos+=length+12
    }
    require(foundEnd && foundData)
}
