package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import org.w3c.dom.Element
import java.util.UUID

internal const val ADVANCED_ASSET_BYTES = 8 * 1024 * 1024
internal val advancedImageExtensions = setOf("png", "jpg", "jpeg", "webp")
private val advancedAssetExtensions = advancedImageExtensions + setOf("svg","ttf","otf","xml")

internal fun advancedAssetPath(path: String, extensions: Set<String> = advancedAssetExtensions): String {
    require(path.length in 1..220 && path.matches(Regex("[A-Za-z0-9_./+-]+")) &&
        WorkspaceSafety.validatePath(path) == path && !WorkspaceSafety.isReservedPath(path) &&
        !isSigningMaterial(path) && path.split('/').none { it.startsWith('.') || it in setOf("build","dist","node_modules") } &&
        path.substringAfterLast('.').lowercase() in extensions) { "Choose an unprotected supported project asset path." }
    return path
}

internal fun advancedAssetRead(storage: WorkspaceStorage, path: String): ByteArray {
    advancedAssetPath(path)
    val entry = requireNotNull(findWorkspaceEntry(storage,path)) { "Asset not found" }
    require(entry.type == FileEntryType.FILE && entry.sizeBytes in 1L..ADVANCED_ASSET_BYTES.toLong()) {
        "Choose a regular asset no larger than 8 MiB."
    }
    return storage.readBytes(path).also { require(it.size.toLong()==entry.sizeBytes) { "Asset changed during read" } }
}

/** Prepared binary file is published using a no-overwrite move. Original stays untouched. */
internal fun advancedAssetExport(storage: WorkspaceStorage, path: String, bytes: ByteArray) {
    require(storage is FileManagementSystem)
    advancedAssetPath(path,advancedImageExtensions)
    require(bytes.size in 1..ADVANCED_ASSET_BYTES)
    val stage="astra-asset-stage-"+UUID.randomUUID()+".bin"
    WorkspaceSafety.withPathLocks(storage,listOf(path,stage)){
        require(!storage.exists(path)) { "Output already exists. Choose a new name." }
        try {
            require(!storage.exists(stage))
            storage.writeBytes(stage,bytes)
            check(storage.readBytes(stage).contentEquals(bytes))
            storage.move(stage,path,false)
            check(storage.readBytes(path).contentEquals(bytes)) { "Output verification failed" }
        } finally {
            if(storage.exists(stage) && storage.readBytes(stage).contentEquals(bytes)) storage.delete(stage)
        }
    }
}

internal fun advancedColor(value: String): String {
    require(value.matches(Regex("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})"))) { "Use #RRGGBB or #AARRGGBB" }
    return value.uppercase()
}

/**
 * Supported editable artwork: an opaque single path at a 24x24 viewport. No remote images,
 * gradients, filters, scripts, transforms, resource references or destructive round-trip of
 * unsupported documents. The Canvas parser provides the rendered shape, never a WebView.
 */
internal data class AdvancedArtwork(val pathData:String,val fill:String){
    init{
        require(fill.matches(Regex("#[0-9a-fA-F]{6}"))) {"Use an opaque #RRGGBB fill"}
        require(pathData.length in 1..2048 && pathData.trimStart().startsWith("M") &&
            pathData.matches(Regex("[MLHVCSQTAZmlhvcsqtaz0-9.,+ eE-]+"))) { "Unsupported path data" }
        require(Regex("""[-+]?(?:[0-9]*\.[0-9]+|[0-9]+\.?)(?:[eE][-+]?[0-9]+)?""").findAll(pathData)
            .all{it.value.toDoubleOrNull()?.let{n->n.isFinite()&&kotlin.math.abs(n)<=240.0}==true}) { "Coordinates must be bounded" }
    }
    fun vector() = """<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:fillColor="$fill" android:pathData="$pathData"/>
</vector>
"""
    fun svg() = """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24">
    <path fill="$fill" d="$pathData"/>
</svg>
"""
}

internal fun advancedArtworkPreset(shape:String,inset:Int,fill:String):AdvancedArtwork{
    require(inset in 1..10)
    val l=inset;val r=24-inset
    val data=when(shape){
        "Rectangle"->"M $l,$l L $r,$l L $r,$r L $l,$r Z"
        "Diamond"->"M 12,$l L $r,12 L 12,$r L $l,12 Z"
        "Circle"->"M $l,12 A ${12-l},${12-l} 0 1,1 $r,12 A ${12-l},${12-l} 0 1,1 $l,12 Z"
        else->error("Unknown shape")
    }
    return AdvancedArtwork(data,fill)
}

internal fun parseAdvancedArtwork(source:String,svg:Boolean):AdvancedArtwork{
    require(source.length in 1..4096)
    val root=xmlRoot(source)
    val expectedRoot=if(svg)"svg" else "vector"
    val rootFields=if(svg)setOf("xmlns","width","height","viewBox")
        else setOf("xmlns:android","android:width","android:height","android:viewportWidth","android:viewportHeight")
    fun attributes(e:Element)= (0 until e.attributes.length).map{e.attributes.item(it).nodeName}.toSet()
    require(root.tagName==expectedRoot && attributes(root)==rootFields) { "Only a single-path 24×24 document is editable here." }
    if(svg) require(root.getAttribute("xmlns")=="http://www.w3.org/2000/svg"&&root.getAttribute("width")=="24"&&
        root.getAttribute("height")=="24"&&root.getAttribute("viewBox")=="0 0 24 24")
    else require(root.getAttribute("xmlns:android")=="http://schemas.android.com/apk/res/android"&&
        listOf("width","height").all{root.getAttribute("android:$it")=="24dp"}&&
        listOf("viewportWidth","viewportHeight").all{root.getAttribute("android:$it")=="24"})
    val children=(0 until root.childNodes.length).map{root.childNodes.item(it)}
    require(children.all{it is Element || it.nodeType==org.w3c.dom.Node.TEXT_NODE && it.nodeValue.isBlank()})
    val path=children.filterIsInstance<Element>().single()
    require(path.tagName=="path"&&path.childNodes.length==0)
    require(attributes(path)==if(svg)setOf("fill","d") else setOf("android:pathData","android:fillColor"))
    return AdvancedArtwork(path.getAttribute(if(svg)"d" else "android:pathData"),path.getAttribute(if(svg)"fill" else "android:fillColor"))
}

internal fun advancedAssetPrefix(path:String):String {
    advancedAssetPath(path,setOf("png","xml"))
    val match=requireNotNull(Regex("""((?:[^/]+/)*res)/drawable/([a-z][a-z0-9_]{0,62})\.(?:png|xml)""").matchEntire(path)) {
        "Choose a foreground in res/drawable (PNG or valid vector XML)."
    }
    return match.groupValues[1]
}

internal fun advancedIconFiles(path:String,name:String,color:String):Map<String,String>{
    val root=advancedAssetPrefix(path)
    require(name.matches(Regex("[a-z][a-z0-9_]{0,47}")))
    val shade=advancedColor(color)
    val foreground=path.substringAfterLast('/').substringBeforeLast('.')
    require(name!=foreground){"Choose a different icon name"}
    return mapOf(
        "$root/drawable/${name}_background.xml" to """<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle"><solid android:color="$shade"/></shape>""",
        "$root/mipmap-anydpi-v26/$name.xml" to """<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@drawable/${name}_background"/><foreground android:drawable="@drawable/$foreground"/></adaptive-icon>""",
        "$root/mipmap-anydpi/$name.xml" to """<layer-list xmlns:android="http://schemas.android.com/apk/res/android"><item android:drawable="@drawable/${name}_background"/><item android:drawable="@drawable/$foreground"/></layer-list>"""
    )
}

internal fun advancedPaletteXml(values:List<String>,prefix:String):String{
    require(prefix.matches(Regex("[a-z][a-z0-9_]{0,31}"))&&values.size in 2..8)
    return buildString{
        appendLine("<resources>")
        values.map(::advancedColor).forEachIndexed{i,c->appendLine("    <color name=\"${prefix}_${i+1}\">$c</color>")}
        appendLine("</resources>")
    }
}
internal fun advancedGradientXml(start:String,end:String,angle:Int):String {
    require(angle in 0..315&&angle%45==0)
    return """<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:startColor="${advancedColor(start)}" android:endColor="${advancedColor(end)}" android:angle="$angle"/>
</shape>
"""
}

internal data class AdvancedAssetReference(val path:String,val line:Int,val evidence:String)
internal fun advancedAssetReferences(path:String,sources:Map<String,String>):List<AdvancedAssetReference>{
    advancedAssetPath(path)
    val name=path.substringAfterLast('/')
    val stem=name.substringBeforeLast('.')
    val type=Regex("""(?:^|/)res/([a-z]+)(?:-[^/]+)?/""").find(path)?.groupValues?.get(1)
    val needles=buildList{
        add(name)
        add(path)
        if(type!=null){add("@$type/$stem");add("R.$type.$stem");add("R.$type.${stem.replace('-','_')}")}
    }
    return buildList{
        sources.forEach{(source,body)->
            if(source!=path)body.lineSequence().forEachIndexed{i,line->
                val needle=needles.firstOrNull{needle->
                    val index=line.indexOf(needle)
                    index>=0 && (index==0 || !line[index-1].isLetterOrDigit() && line[index-1]!='_') &&
                        line.getOrNull(index+needle.length)?.let{!it.isLetterOrDigit()&&it!='_'}!=false
                }
                if(needle!=null&&size<160)add(AdvancedAssetReference(source,i+1,needle))
            }
        }
    }
}


/** Read a single selected Unicode cmap table. No font code is executed. Formats 4 and 12,
 * mandatory maxp glyph bound, monotone non-overlapping segments/groups, bounded directory. */
internal data class AdvancedFontCoverage(val format:Int,val glyphCount:Int,val totalMapped:Int,val sampleMapped:Int,val sampleTotal:Int)
internal fun advancedFontCoverage(bytes:ByteArray,sample:String):AdvancedFontCoverage {
    require(bytes.size in 12..ADVANCED_ASSET_BYTES&&sample.length<=140)
    val input=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.BIG_ENDIAN)
    fun u16(at:Int):Int{require(at>=0&&at<=bytes.size-2);return input.getShort(at).toInt() and 0xffff}
    fun u32(at:Int):Long{require(at>=0&&at<=bytes.size-4);return input.getInt(at).toLong() and 0xffffffffL}
    fun tag(at:Int):String{require(at>=0&&at<=bytes.size-4);return bytes.copyOfRange(at,at+4).toString(Charsets.US_ASCII)}
    require(u32(0)==0x10000L||tag(0) in setOf("OTTO","true"))
    val num=u16(4);require(num in 1..128&&12+16*num<=bytes.size)
    val tables=linkedMapOf<String,Pair<Int,Int>>()
    repeat(num){i->
        val at=12+16*i;val name=tag(at);val pos=u32(at+8);val len=u32(at+12)
        require(pos<=bytes.size.toLong()&&len<=bytes.size.toLong()-pos)
        require(tables.put(name,pos.toInt() to len.toInt())==null){"Duplicate font table"}
    }
    val (maxp,maxLen)=requireNotNull(tables["maxp"]);require(maxLen>=6)
    val glyphs=u16(maxp+4);require(glyphs>0)
    val (cmap,cmapLen)=requireNotNull(tables["cmap"]);require(cmapLen>=4&&u16(cmap)==0)
    val count=u16(cmap+2);require(count in 1..128&&4+8*count<=cmapLen)
    data class Candidate(val format:Int,val start:Int,val length:Int)
    val candidates=mutableListOf<Candidate>()
    repeat(count){i->
        val entry=cmap+4+8*i;val platform=u16(entry);val encoding=u16(entry+2)
        if(platform==0||platform==3&&encoding in setOf(1,10)){
            val offset=u32(entry+4)
            require(offset>=4+8L*count&&offset<=cmapLen-2L)
            val start=cmap+offset.toInt()
            val format=u16(start)
            if(format==4||format==12){
                val length=if(format==4){require(offset<=cmapLen-4L);u16(start+2).toLong()}
                    else{require(offset<=cmapLen-8L);u32(start+4)}
                require(length>=16)
                require(length<=cmapLen-offset)
                candidates+=Candidate(format,start,length.toInt())
            }
        }
    }
    val selected=requireNotNull(candidates.sortedByDescending{it.format}.firstOrNull()){"Font has no supported Unicode cmap format 4 or 12"}
    val (format,start,length)=selected
    val requested=sample.codePoints().toArray().filter{!Character.isWhitespace(it)}
    val found=mutableSetOf<Int>()
    var mapped=0
    fun scalar(cp:Int)=cp in 0..0x10ffff&&cp !in 0xd800..0xdfff
    if(format==4){
        val segx2=u16(start+6)
        require(segx2 in 2..8192&&segx2%2==0)
        val n=segx2/2
        require(16+8*n<=length)
        val endAt=start+14
        val startAt=endAt+2*n+2
        val deltaAt=startAt+2*n
        val rangeAt=deltaAt+2*n
        require(u16(endAt+2*n)==0)
        var previous=-1
        repeat(n){i->
            val end=u16(endAt+2*i);val begin=u16(startAt+2*i)
            require(begin>previous&&begin<=end);previous=end
            val delta=u16(deltaAt+2*i)
            val range=u16(rangeAt+2*i)
            val word=rangeAt+2*i
            if(range!=0)require(range%2==0&&word+range>=rangeAt+2*n&&word.toLong()+range+2L*(end-begin)+2<=start.toLong()+length)
            for(cp in begin..end){
                if(cp==0xffff||!scalar(cp))continue
                val glyph=if(range==0)(cp+delta) and 0xffff
                    else{val entry=u16(word+range+(cp-begin)*2);if(entry==0)0 else (entry+delta) and 0xffff}
                require(glyph<glyphs){"Font cmap refers to an invalid glyph"}
                if(glyph!=0){mapped++;if(cp in requested)found+=cp}
            }
        }
        require(previous==0xffff)
    }else{
        require(u16(start+2)==0&&length>=16)
        val groups=u32(start+12)
        require(groups in 1L..65536L&&16+12L*groups<=length)
        var previous=-1
        repeat(groups.toInt()){i->
            val at=start+16+12*i;val first=u32(at);val last=u32(at+4);val firstGlyph=u32(at+8)
            require(first>previous&&first<=last&&last<=0x10ffffL&&firstGlyph+last-first<glyphs.toLong())
            val lo=first.toInt();val hi=last.toInt();previous=hi
            val mappedLo=if(firstGlyph==0L)lo+1 else lo
            if(mappedLo<=hi){
                val surrogateOverlap=maxOf(0,minOf(hi,0xdfff)-maxOf(mappedLo,0xd800)+1)
                mapped+=hi-mappedLo+1-surrogateOverlap
                requested.filterTo(found){scalar(it)&&it in mappedLo..hi}
            }
        }
    }
    return AdvancedFontCoverage(format,glyphs,mapped,requested.count{it in found},requested.size)
}
