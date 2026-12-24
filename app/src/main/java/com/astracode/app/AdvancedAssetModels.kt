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


internal const val ADVANCED_ASSET_STAGE_ROOT=".astracode-operations/asset-export"
private val assetStageName=Regex("asset-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
internal data class AdvancedAssetStageReceipt(val target:String,val size:Int,val digest:String){
    init{
        advancedAssetPath(target,advancedImageExtensions)
        require(size in 1..ADVANCED_ASSET_BYTES&&digest.matches(Regex("[0-9a-f]{64}")))
    }
    fun encode()="ASTRA_ASSET_EXPORT_V1\n"+target+"\n"+size+"\n"+digest+"\n"
    companion object{
        fun parse(text:String):AdvancedAssetStageReceipt{
            require(text.length<=500)
            val lines=text.split('\n')
            require(lines.size==5&&lines.first()=="ASTRA_ASSET_EXPORT_V1"&&lines.last().isEmpty())
            return AdvancedAssetStageReceipt(lines[1],requireNotNull(lines[2].toIntOrNull()),lines[3])
        }
    }
}
internal data class AdvancedAssetStage(val id:String,val receipt:AdvancedAssetStageReceipt?,val payloadPresent:Boolean,val problem:String?){
    val recoverable get()=receipt!=null&&problem==null
}

private fun stageFolder(id:String):String {
    require(assetStageName.matches(id)){"Unrecognized asset staging ID"}
    return "$ADVANCED_ASSET_STAGE_ROOT/$id"
}
private fun stageReceipt(storage:WorkspaceStorage,folder:String):AdvancedAssetStageReceipt {
    val entries=storage.listDirectory(folder)
    val rec=requireNotNull(entries.singleOrNull{it.name=="receipt.txt"}){"No unique staging receipt"}
    require(rec.type==FileEntryType.FILE&&rec.sizeBytes in 1L..500L)
    val text=storage.readTextFresh(rec.path)
    require(!text.wasRepaired&&!text.hadLeadingBom)
    return AdvancedAssetStageReceipt.parse(text.text)
}
private fun verifiedStage(storage:WorkspaceStorage,id:String):AdvancedAssetStage{
    val folder=stageFolder(id)
    val receipt=stageReceipt(storage,folder)
    val entries=storage.listDirectory(folder)
    require(entries.size in 1..2&&entries.all{it.type==FileEntryType.FILE&&it.name in setOf("receipt.txt","payload.bin")}){"Stage contains unexpected files; preserved"}
    val payload=entries.firstOrNull{it.name=="payload.bin"}
    if(payload!=null){
        require(payload.sizeBytes==receipt.size.toLong()&&contentId(storage.readBytes(payload.path))==receipt.digest){"Stage bytes do not match receipt; preserved"}
    }
    // A receipt-only stage interrupted before writing bytes is safe to forget if target
    // absent. If target exists and does not match, preserve ambiguous evidence.
    if(payload==null&&storage.exists(receipt.target)){
        val target=advancedAssetRead(storage,receipt.target)
        require(target.size==receipt.size&&contentId(target)==receipt.digest){"Published target differs from receipt; preserved"}
    }
    return AdvancedAssetStage(id,receipt,payload!=null,null)
}

internal fun inspectAdvancedAssetStages(storage:WorkspaceStorage):List<AdvancedAssetStage>{
    require(storage is FileManagementSystem)
    if(!storage.exists(ADVANCED_ASSET_STAGE_ROOT))return emptyList()
    val items=storage.listDirectory(ADVANCED_ASSET_STAGE_ROOT)
    require(items.size<=64){"Too many staging items; inspect recovery folder manually"}
    return items.sortedBy{it.name}.map{entry->
        if(entry.type!=FileEntryType.DIRECTORY||!assetStageName.matches(entry.name)){
            AdvancedAssetStage(entry.name,null,false,"Unrecognized staging entry; preserved")
        }else runCatching{verifiedStage(storage,entry.name)}.getOrElse{
            AdvancedAssetStage(entry.name,null,false,"Receipt, payload or output cannot be verified; preserved")
        }
    }
}

/** Only remove exact reviewed app-owned temporary bytes or receipt, never the output.
 * No recursive removal: unexpected or concurrently added entries cannot be deleted. */
internal fun cleanAdvancedAssetStage(storage:WorkspaceStorage,expected:AdvancedAssetStage){
    require(storage is FileManagementSystem&&expected.recoverable)
    val receipt=requireNotNull(expected.receipt)
    WorkspaceSafety.withPathLocks(storage,listOf(receipt.target)){
        cleanAdvancedAssetStageLocked(storage,expected)
    }
}
private fun cleanAdvancedAssetStageLocked(storage:WorkspaceStorage,expected:AdvancedAssetStage){
    val verified=verifiedStage(storage,expected.id)
    require(verified==expected){"Staging evidence changed; inspect again"}
    val folder=stageFolder(expected.id)
    if(verified.payloadPresent)storage.delete("$folder/payload.bin",recursive=false)
    // Reconfirm receipt and only expected remaining entry before deleting receipt.
    require(stageReceipt(storage,folder)==verified.receipt&&storage.listDirectory(folder).map{it.name}==listOf("receipt.txt"))
    storage.delete("$folder/receipt.txt",recursive=false)
    require(storage.listDirectory(folder).isEmpty()){"Unexpected staging file retained"}
    storage.delete(folder,recursive=false)
}

/** Prepared binary file is published using a no-overwrite move, with an app-owned hidden
 * staging receipt for explicit restart cleanup. The original and pre-existing output remain untouched. */
internal fun advancedAssetExport(storage: WorkspaceStorage, path: String, bytes: ByteArray) {
    require(storage is FileManagementSystem)
    advancedAssetPath(path,advancedImageExtensions)
    require(bytes.size in 1..ADVANCED_ASSET_BYTES)
    val id="asset-"+UUID.randomUUID()
    val folder=stageFolder(id)
    val receipt=AdvancedAssetStageReceipt(path,bytes.size,contentId(bytes))
    WorkspaceSafety.withPathLocks(storage,listOf(path)){
        require(!storage.exists(path)) { "Output already exists. Choose a new name." }
        if(!storage.exists(ADVANCED_ASSET_STAGE_ROOT))storage.createDirectory(ADVANCED_ASSET_STAGE_ROOT)
        val stages=storage.listDirectory(ADVANCED_ASSET_STAGE_ROOT)
        require(stages.size<64){"Inspect interrupted asset staging before exporting more."}
        require(!storage.exists(folder))
        storage.createDirectory(folder)
        try {
            storage.writeText("$folder/receipt.txt",receipt.encode())
            require(stageReceipt(storage,folder)==receipt)
            storage.writeBytes("$folder/payload.bin",bytes)
            require(verifiedStage(storage,id)==AdvancedAssetStage(id,receipt,true,null))
            storage.move("$folder/payload.bin",path,false)
            check(storage.readBytes(path).contentEquals(bytes)) { "Output verification failed" }
        } finally {
            // Normal completion/failure cleans only exact own receipt and bytes. If the
            // process is killed or evidence changes, the hidden record survives for review.
            runCatching{
                val stage=verifiedStage(storage,id)
                require(stage.receipt==receipt)
                cleanAdvancedAssetStageLocked(storage,stage)
            }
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

internal data class AdvancedAssetReference(val path:String,val line:Int,val evidence:String,val column:Int=1)
internal fun advancedAssetReferences(path:String,sources:Map<String,String>):List<AdvancedAssetReference>{
    advancedAssetPath(path)
    val name=path.substringAfterLast('/')
    val stem=name.substringBeforeLast('.')
    val type=Regex("""(?:^|/)res/([a-z]+)(?:-[^/]+)?/""").find(path)?.groupValues?.get(1)
    val needles=buildList{
        add(name)
        add(path)
        if(type!=null){add("@$type/$stem");add("R.$type.$stem");add("R.$type.${stem.replace('-','_')}")}
    }.distinct().sortedByDescending{it.length}
    fun boundary(c:Char?)=c==null||(!c.isLetterOrDigit()&&c!='_')
    return buildList{
        scan@ for((source,body) in sources){
            if(source==path)continue
            for((i,line) in body.lineSequence().withIndex()){
                if(size>=160)break@scan
                val matches=mutableListOf<Pair<Int,String>>()
                val remaining=160-size
                needlesLoop@ for(needle in needles){
                    var from=0
                    // Earlier prefix false positives must not suppress a later exact
                    // occurrence on the same line. Check every occurrence independently.
                    while(from<=line.length-needle.length){
                        val index=line.indexOf(needle,from)
                        if(index<0)break
                        from=index+1
                        val end=index+needle.length
                        // Full path contains its filename; represent that overlap once,
                        // while retaining repeated non-overlapping references and columns.
                        if(boundary(line.getOrNull(index-1))&&boundary(line.getOrNull(end))&&
                            matches.none{(other,word)->index<other+word.length&&end>other}){
                            matches+=index to needle
                            if(matches.size>=remaining)break@needlesLoop
                        }
                    }
                }
                matches.sortedBy{it.first}.forEach{(at,needle)->add(AdvancedAssetReference(source,i+1,needle,at+1))}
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


internal const val ADVANCED_LINT_REPORT = "app/build/reports/lint-results-debug.xml"
private const val ADVANCED_LINT_REPORT_LIMIT=2*1024*1024
private val lintAssetName=Regex("""app/src/main/res/(drawable|mipmap|font|raw)(?:-[A-Za-z0-9_-]+)?/([a-z][a-z0-9_]{0,62})\.(png|jpg|jpeg|webp|ttf|otf|svg|xml)""")

internal fun advancedLintResource(path:String):String?{
    val match=lintAssetName.matchEntire(path)?:return null
    val type=match.groupValues[1]
    val ext=match.groupValues[3]
    // Do not treat arbitrary XML containers as a single removable resource.
    if(ext=="xml")return null
    if(type=="font"&&ext !in setOf("ttf","otf"))return null
    if(type in setOf("drawable","mipmap")&&ext !in advancedImageExtensions)return null
    return "R.$type."+match.groupValues[2]
}

internal fun advancedLintCandidates(rootPath:String,xml:String):Set<String>{
    require(xml.toByteArray(Charsets.UTF_8).size in 1..ADVANCED_LINT_REPORT_LIMIT)
    require(!xml.contains("http://www.w3.org/2001/XInclude"))
    val root=xmlRoot(xml)
    require(root.tagName=="issues"&&(root.getAttribute("format").toIntOrNull()?:0) in 1..10&&
        root.getAttribute("by").startsWith("lint",ignoreCase=true)){"Expected Android lint XML report"}
    val issues=root.getElementsByTagName("issue")
    require(issues.length<=4000){"Lint issue limit exceeded"}
    fun locationToPath(raw:String):String?{
        if(raw.length>800||raw.any(Char::isISOControl)||'\\' in raw)return null
        val path=when{
            raw.startsWith(rootPath.trimEnd('/')+"/")->raw.removePrefix(rootPath.trimEnd('/')+"/")
            raw.startsWith("app/")->raw
            raw.startsWith("src/main/")->"app/$raw"
            else->return null
        }
        return path.takeIf{advancedLintResource(it)!=null&&runCatching{advancedAssetPath(it)}.isSuccess}
    }
    return buildSet{
        repeat(issues.length){i->
            val row=issues.item(i) as Element
            if(row.parentNode!=root||row.getAttribute("id")!="UnusedResources"||
                row.getAttribute("severity") !in setOf("Warning","Error","Fatal"))return@repeat
            val locations=row.getElementsByTagName("location")
            // Qualified alternatives/manifests or multiple locations are intentionally not
            // claimed as single-file removal candidates.
            if(locations.length!=1)return@repeat
            val location=locations.item(0) as Element
            if(location.parentNode!=row)return@repeat
            val path=locationToPath(location.getAttribute("file"))?:return@repeat
            val key=requireNotNull(advancedLintResource(path))
            val message=row.getAttribute("message")
            require(message.length<=4096)
            if(!Regex("(?<![A-Za-z0-9_])"+Regex.escape(key)+"(?![A-Za-z0-9_])").containsMatchIn(message))return@repeat
            add(path)
            require(size<=256){"Too many unused-resource findings; narrow the project"}
        }
    }
}

/** Exact bounded non-generated input bytes, including binary assets. Excluded generated/cache
 * and Astra recovery dirs mirror the build snapshot policy; symlinks and signing inputs refuse. */
internal fun advancedLintInputFingerprint(root:java.io.File,cancel:()->Unit={}):ArtifactInputFingerprint{
    val canonical=root.canonicalFile
    require(root.absoluteFile==canonical&&canonical.isDirectory)
    val base=canonical.toPath()
    val digests=linkedMapOf<String,String>()
    val excluded=setOf(".git",".gradle",".idea",".dart_tool","node_modules","build","dist",".next",".venv","venv","__pycache__","target")
    var total=0L
    java.nio.file.Files.walkFileTree(base,object:java.nio.file.SimpleFileVisitor<java.nio.file.Path>(){
        private fun name(path:java.nio.file.Path)=base.relativize(path).toString().replace(java.io.File.separatorChar,'/')
        override fun preVisitDirectory(dir:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{
            cancel()
            if(dir!=base&&(dir.fileName.toString() in excluded||WorkspaceSafety.isReservedPath(name(dir))))return java.nio.file.FileVisitResult.SKIP_SUBTREE
            require(!attrs.isSymbolicLink)
            return java.nio.file.FileVisitResult.CONTINUE
        }
        override fun visitFile(file:java.nio.file.Path,attrs:java.nio.file.attribute.BasicFileAttributes):java.nio.file.FileVisitResult{
            cancel()
            val path=name(file)
            if(WorkspaceSafety.isReservedPath(path))return java.nio.file.FileVisitResult.CONTINUE
            require(attrs.isRegularFile&&!attrs.isSymbolicLink&&path.length in 1..240&&path.none(Char::isISOControl)){"Unsupported input file"}
            require(!isSigningMaterial(path)){"Move protected signing inputs out of the project before checking unused resources."}
            require(digests.size<10000&&attrs.size() in 0L..(256L*1024*1024-total)){"Lint input scan exceeds 256 MiB / 10,000 files."}
            val md=java.security.MessageDigest.getInstance("SHA-256")
            val buffer=ByteArray(65536);var read=0L
            java.nio.file.Files.newInputStream(file,java.nio.file.StandardOpenOption.READ,java.nio.file.LinkOption.NOFOLLOW_LINKS).use{input->
                while(true){
                    cancel()
                    val n=input.read(buffer)
                    if(n<0)break
                    require(n>0);read+=n
                    require(read<=attrs.size())
                    md.update(buffer,0,n)
                }
            }
            val after=java.nio.file.Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes::class.java,java.nio.file.LinkOption.NOFOLLOW_LINKS)
            require(after.isRegularFile&&after.size()==read&&attrs.size()==read&&attrs.lastModifiedTime()==after.lastModifiedTime()&&attrs.fileKey()==after.fileKey()){"Input changed during scan"}
            digests[path]=md.digest().joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
            total+=read
            return java.nio.file.FileVisitResult.CONTINUE
        }
    })
    require(digests.isNotEmpty())
    val digest=contentId(digests.toSortedMap().entries.joinToString("\n"){(path,hash)->path.length.toString()+":"+path+":"+hash}.toByteArray())
    return ArtifactInputFingerprint(digest,digests.size,total)
}

internal fun advancedLintReportRead(storage:WorkspaceStorage):ByteArray{
    val entry=requireNotNull(findWorkspaceEntry(storage,ADVANCED_LINT_REPORT)){"Expected generated Android lint report not found."}
    require(entry.type==FileEntryType.FILE&&entry.sizeBytes in 1L..ADVANCED_LINT_REPORT_LIMIT.toLong()){"Lint XML must be a bounded regular file (2 MiB)."}
    return storage.readBytes(ADVANCED_LINT_REPORT).also{require(it.size.toLong()==entry.sizeBytes)}
}
internal fun advancedLintDecode(bytes:ByteArray)=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()

internal data class AdvancedLintReceipt(
    val inputs:ArtifactInputFingerprint,val reportDigest:String,val assets:Map<String,String>,val previousReport:String?
)
internal fun advancedLintReceipt(storage:WorkspaceStorage,root:java.io.File,input:ArtifactInputFingerprint,
    report:ByteArray,previous:String?,cancel:()->Unit={}):AdvancedLintReceipt{
    val found=advancedLintCandidates(root.path,advancedLintDecode(report))
    val assets=linkedMapOf<String,String>();var total=0L
    found.sorted().forEach{path->
        cancel()
        if(storage.exists(path)){
            val bytes=advancedAssetRead(storage,path)
            total+=bytes.size
            require(total<=64L*1024*1024){"Unused asset candidate bytes exceed 64 MiB"}
            assets[path]=contentId(bytes)
        }
    }
    require(advancedLintInputFingerprint(root,cancel)==input){"Inputs changed during lint; evidence not attached."}
    require(contentId(advancedLintReportRead(storage))==contentId(report)){"Lint report changed during verification."}
    return AdvancedLintReceipt(input,contentId(report),assets,previous)
}

internal fun verifyAdvancedLintRemoval(storage:WorkspaceStorage,root:java.io.File,receipt:AdvancedLintReceipt,path:String,cancel:()->Unit={}):ByteArray{
    require(advancedLintResource(path)!=null&&path in receipt.assets){"No lint evidence for this asset"}
    require(advancedLintInputFingerprint(root,cancel)==receipt.inputs){"Project inputs changed; rerun lint."}
    val report=advancedLintReportRead(storage)
    require(contentId(report)==receipt.reportDigest&&path in advancedLintCandidates(root.path,advancedLintDecode(report))){"Lint evidence changed; rerun lint."}
    return advancedAssetRead(storage,path).also{require(contentId(it)==receipt.assets[path]){"Asset changed; rerun lint."}}
}
