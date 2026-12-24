package com.astracode.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.connectors.ActivityKind
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File


internal fun DevelopmentRun.requireAssetArchitectEdit(){
    check(!prefs.getBoolean("chat-plan-$workspace",false)){"Leave Plan mode before making development changes."}
}
private fun assetColor(value:String):Color=Color(android.graphics.Color.parseColor(advancedColor(value)))
private fun validArtwork(art:AdvancedArtwork): android.graphics.Path{
    val path=requireNotNull(PathParser.createPathFromPathData(art.pathData))
    require(!path.isEmpty){"Path must draw a shape"}
    val bounds=android.graphics.RectF()
    path.computeBounds(bounds,true)
    require(listOf(bounds.left,bounds.right,bounds.top,bounds.bottom).all{it.isFinite()&&kotlin.math.abs(it)<=240f}){"Path bounds exceed supported artwork"}
    return path
}

@Composable
internal fun Bench.advancedAssetsPanel(access:ChatAccess){
    SectionHeading("AstraAssets · Offline asset studio")
    Note("Edit artwork, compress images, inspect fonts and trace asset references. Everything stays in this project. Preview before applying; generated source supports a bounded local subset.")
    if(!access.privateProject){Note("Open a private project first.");return}
    var mode by remember{mutableStateOf("Artwork")}
    choices(listOf("Artwork","Adaptive icon","Image lab","Font lab","Palette","References"),mode){mode=it}
    key(mode){
        when(mode){
            "Artwork"->advancedArtworkEditor()
            "Adaptive icon"->advancedAdaptiveIcon()
            "Image lab"->advancedRasterLab()
            "Font lab"->advancedFontLab()
            "Palette"->advancedPalettePanel()
            "References"->advancedReferencePanel(access)
        }
    }
}

@Composable
private fun ArtworkRender(art:AdvancedArtwork?){
    val path=remember(art){art?.let{runCatching{validArtwork(it)}.getOrNull()}}
    val fg=art?.let{runCatching{android.graphics.Color.parseColor(it.fill)}.getOrNull()}
    Canvas(Modifier.fillMaxWidth().height(176.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh,RoundedCornerShape(12.dp)).testTag("advanced-artwork-preview")){
        if(path!=null&&fg!=null){
            drawIntoCanvas{canvas->
                val native=canvas.nativeCanvas
                val sizePx=minOf(size.width,size.height)*0.76f
                val save=native.save()
                native.translate((size.width-sizePx)/2,(size.height-sizePx)/2)
                native.scale(sizePx/24f,sizePx/24f)
                native.clipRect(0f,0f,24f,24f)
                native.drawPath(path,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=fg;style=android.graphics.Paint.Style.FILL})
                native.restoreToCount(save)
            }
        }
    }
}

@Composable
private fun Bench.advancedArtworkEditor(){
    var type by remember{mutableStateOf("Android vector")}
    var color by remember{mutableStateOf("#40AB87")}
    var shape by remember{mutableStateOf("Diamond")}
    var inset by remember{mutableIntStateOf(3)}
    var data by remember{mutableStateOf(advancedArtworkPreset("Diamond",3,"#40AB87").pathData)}
    var path by remember{mutableStateOf("")}
    var loaded by remember{mutableStateOf<Pair<String,String>?>(null)}
    var revision by remember{mutableStateOf<Revision?>(null)}
    fun clear(){revision=null}
    fun preset(s:String,i:Int){data=advancedArtworkPreset(s,i,"#40AB87").pathData;clear()}
    choices(listOf("Android vector","SVG"),type){type=it;loaded=null;path="";clear()}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Text("24 × 24 canvas",style=MaterialTheme.typography.labelLarge)
        Text("single editable path",style=MaterialTheme.typography.labelSmall)
    }
    val art=remember(data,color){runCatching{AdvancedArtwork(data,color).also{validArtwork(it)}}.getOrNull()}
    ArtworkRender(art)
    choices(listOf("Rectangle","Diamond","Circle","Custom"),shape){shape=it;if(it!="Custom")preset(it,inset)}
    if(shape!="Custom"){
        Text("Shape inset: $inset / 24")
        Slider(inset.toFloat(),{inset=it.toInt().coerceIn(1,10);preset(shape,inset)},enabled=idle,valueRange=1f..10f,steps=8)
    }
    OutlinedTextField(color,{color=it.take(7);clear()},label={Text("Fill #RRGGBB")},enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(data,{data=it.take(2048);shape="Custom";clear()},label={Text("Path commands")},enabled=idle,maxLines=4,modifier=Modifier.fillMaxWidth())
    if(art==null)Note("Path or fill invalid; preview and export unavailable.")
    OutlinedTextField(path,{path=it.take(220);loaded=null;clear()},label={Text("Project-relative output or existing source")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    task("Load editable artwork",path.isNotEmpty()){
        val target=advancedAssetPath(path,setOf(if(type=="SVG")"svg" else "xml"))
        authorize(ChatTool.READ,"Load the selected supported vector/SVG source.")
        val old=withContext(Dispatchers.IO){requireNotNull(projectText(storage,target))}
        val actual=withContext(Dispatchers.Default){parseAdvancedArtwork(old,type=="SVG").also{validArtwork(it)}}
        data=actual.pathData;color=actual.fill;shape="Custom";loaded=target to old;clear()
        "Loaded editable source"
    }
    Note("Supported import: opaque single-path 24×24 SVG/vector with no extra attributes or external resources. Unsupported documents are not rewritten.")
    task("Prepare artwork change",path.isNotBlank()&&art!=null){
        val target=advancedAssetPath(path,setOf(if(type=="SVG")"svg" else "xml"))
        if(withContext(Dispatchers.IO){storage.exists(target)})authorize(ChatTool.READ,"Verify the selected source before previewing its edit.")
        val existing=withContext(Dispatchers.IO){projectText(storage,target)}
        require(existing==null || loaded==(target to existing)){"Load the exact existing source first"}
        val artwork=requireNotNull(art)
        val after=if(type=="SVG")artwork.svg() else artwork.vector()
        require(after!=existing)
        revision=Revision(target,existing,after)
        "Prepared exact source change."
    }
    revision?.let{change->
        SelectionContainer{Text(exactDroidReviewDiff(change),style=MaterialTheme.typography.bodySmall)}
        task("Review and save artwork"){
            requireAssetArchitectEdit()
            require(revision==change)
            require(withContext(Dispatchers.IO){projectText(storage,change.path)==change.before}){"Source changed; load again"}
            check(gate.review("Apply artwork source?",exactDroidReviewDiff(change),"Save"))
            requireAssetArchitectEdit()
            checkpoint();applyBatch(listOf(change),true)
            loaded=change.path to requireNotNull(change.after);clear()
            "Saved ${change.path}"
        }
    }
}

@Composable
private fun Bench.advancedAdaptiveIcon(){
    var path by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("astra_launcher")}
    var color by remember{mutableStateOf("#233E38")}
    var artwork by remember{mutableStateOf<AdvancedArtwork?>(null)}
    var raster by remember{mutableStateOf<Bitmap?>(null)}
    var sourceDigest by remember{mutableStateOf("")}
    var prepared by remember{mutableStateOf<Map<String,String>?>(null)}
    fun resetSource(){artwork=null;raster=null;sourceDigest="";prepared=null}
    Note("Use existing project artwork in a drawable folder to generate adaptive and fallback launcher definitions. Manifest stays unchanged; choose generated icon after reviewing build results.")
    OutlinedTextField(path,{path=it.take(220);resetSource()},label={Text("Foreground: res/drawable/name.png or .xml")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Inspect foreground",path.isNotBlank()){
        advancedAssetPrefix(path)
        authorize(ChatTool.READ,"Read the selected drawable asset.")
        val bytes=withContext(Dispatchers.IO){advancedAssetRead(storage,path)}
        val isVector=path.endsWith(".xml")
        if(isVector){
            artwork=withContext(Dispatchers.Default){parseAdvancedArtwork(withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))},false).also{validArtwork(it)}}
            raster=null
        }else{raster=withContext(Dispatchers.Default){decodeAdvancedRaster(bytes)};artwork=null}
        sourceDigest=contentId(bytes);prepared=null
        "Foreground inspected · SHA-256 $sourceDigest"
    }
    OutlinedTextField(name,{name=it.take(48);prepared=null},label={Text("Icon resource name")},enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(color,{color=it.take(9);prepared=null},label={Text("Background color")},enabled=idle,modifier=Modifier.fillMaxWidth())
    val shade=remember(color){runCatching{assetColor(color)}.getOrNull()}
    Box(Modifier.fillMaxWidth().height(168.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh,RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
        Box(Modifier.size(112.dp).background(shade?:MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(30.dp)),contentAlignment=Alignment.Center){
            raster?.let{Image(it.asImageBitmap(),"Launcher foreground",Modifier.size(88.dp))}
            artwork?.let{ArtMaskPreview(it)}
        }
    }
    task("Prepare adaptive icon files",sourceDigest.isNotEmpty()&&shade!=null){
        val expected=sourceDigest
        val files=withContext(Dispatchers.IO){
            require(contentId(advancedAssetRead(storage,path))==expected){"Foreground changed; inspect again"}
            advancedIconFiles(path,name,color).also{require(it.keys.none{p->storage.exists(p)}){"Choose an unused icon name"}}
        }
        prepared=files
        "Prepared ${files.size} XML files"
    }
    prepared?.let{files->
        files.forEach{(p,s)->SelectionContainer{Text(p+"\n"+s,style=MaterialTheme.typography.bodySmall)}}
        task("Review and create adaptive icon"){
            requireAssetArchitectEdit()
            require(prepared==files&&sourceDigest.isNotEmpty())
            check(gate.review("Create launcher resources?",files.entries.joinToString("\n\n"){it.key+"\n"+it.value},"Create XML"))
            require(withContext(Dispatchers.IO){contentId(advancedAssetRead(storage,path))==sourceDigest}){"Foreground changed"}
            requireAssetArchitectEdit()
            makeFiles(files);prepared=null
            "Created adaptive and fallback icon resources."
        }
    }
}

@Composable
private fun ArtMaskPreview(art:AdvancedArtwork){
    val path=remember(art){validArtwork(art)}
    Canvas(Modifier.size(88.dp)){
        drawIntoCanvas{canvas->
            val native=canvas.nativeCanvas;val token=native.save()
            native.scale(size.width/24,size.height/24);native.clipRect(0f,0f,24f,24f)
            native.drawPath(path,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=android.graphics.Color.parseColor(art.fill)})
            native.restoreToCount(token)
        }
    }
}

internal fun decodeAdvancedRaster(bytes:ByteArray):Bitmap{
    require(bytes.size in 1..ADVANCED_ASSET_BYTES)
    val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
    require(options.outMimeType in setOf("image/png","image/jpeg","image/webp") && options.outWidth in 1..4096&&options.outHeight in 1..4096&&
        options.outWidth.toLong()*options.outHeight<=4_000_000L){"Unsupported image or decoded dimensions exceed four megapixels."}
    return requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888}))
}

internal fun advancedRasterConvert(bitmap:Bitmap,format:String,quality:Int,maxEdge:Int):ByteArray{
    require(quality in 10..100 && maxEdge in 32..4096)
    val factor=minOf(1f,maxEdge.toFloat()/maxOf(bitmap.width,bitmap.height))
    val scaled=if(factor<1)Bitmap.createScaledBitmap(bitmap,(bitmap.width*factor).toInt().coerceAtLeast(1),(bitmap.height*factor).toInt().coerceAtLeast(1),true)else bitmap
    try{
        val codec=when(format){
            "png"->Bitmap.CompressFormat.PNG
            "jpg"->Bitmap.CompressFormat.JPEG
            "webp"->Bitmap.CompressFormat.WEBP
            else->error("Unsupported output codec")
        }
        val stream=ByteArrayOutputStream()
        check(scaled.compress(codec,quality,stream)){"Image encoding failed"}
        return stream.toByteArray().also{require(it.size in 1..ADVANCED_ASSET_BYTES){"Output exceeds 8 MiB"}}
    }finally{if(scaled!==bitmap)scaled.recycle()}
}

private data class AdvancedRaster(val path:String,val digest:String,val size:Int,val bitmap:Bitmap)
private data class AdvancedRasterResult(val target:String,val bytes:ByteArray,val bitmap:Bitmap)


@Composable
private fun Bench.advancedImageStageRecovery(){
    var stages by remember{mutableStateOf<List<AdvancedAssetStage>?>(null)}
    SectionHeading("Interrupted image export recovery")
    Note("Temporary image bytes and their exact receipt are stored in hidden app-owned project staging. Review verified held copies; cleanup never touches the original or published output. Unrecognized or changed entries are preserved.")
    task("Inspect interrupted image exports"){
        authorize(ChatTool.READ,"Inspect exact app-owned temporary image receipts and bytes.")
        val checked=withContext(Dispatchers.IO){inspectAdvancedAssetStages(storage)}
        stages=checked
        "${checked.size} interrupted staging entries; ${checked.count{it.recoverable}} eligible for reviewed cleanup."
    }
    stages?.let{entries->
        if(entries.isEmpty())Note("No interrupted staging entries.")
        entries.forEach{entry->
            Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
                Column(Modifier.fillMaxWidth().padding(10.dp)){
                    val receipt=entry.receipt
                    if(receipt==null){
                        Text("Unverified stage")
                        Note(entry.problem.orEmpty()+" · "+entry.id.filterNot(Char::isISOControl).take(100))
                    }else{
                        Text(receipt.target,style=MaterialTheme.typography.titleSmall)
                        Note((if(entry.payloadPresent)"Exact temporary copy" else "Receipt only")+
                            " · ${receipt.size} bytes · SHA-256 ${receipt.digest}")
                        task("Review staging cleanup",entry.recoverable){
                            requireAssetArchitectEdit()
                            check(gate.review("Clear this interrupted image staging record?",
                                receipt.target+"\nOnly the exact hidden temp copy/receipt will be removed. Any existing published output and original source remain untouched.","Clear staging"))
                            requireAssetArchitectEdit()
                            withGuardedLocalMutation {
                                withContext(NonCancellable+Dispatchers.IO){cleanAdvancedAssetStage(storage,entry)}
                            }
                            stages=withContext(Dispatchers.IO){inspectAdvancedAssetStages(storage)}
                            "Verified staging cleanup complete."
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bench.advancedRasterLab(){
    advancedImageStageRecovery()
    var path by remember{mutableStateOf("")}
    var source by remember{mutableStateOf<AdvancedRaster?>(null)}
    var result by remember{mutableStateOf<AdvancedRasterResult?>(null)}
    var target by remember{mutableStateOf("")}
    var format by remember{mutableStateOf("png")}
    var quality by remember{mutableIntStateOf(85)}
    var size by remember{mutableStateOf("1024")}
    Note("Convert or compress the selected PNG/JPEG/WebP image offline into a new file. Static bitmap only; animations, metadata and color profiles are not preserved. JPEG loses transparency. Source is never overwritten.")
    OutlinedTextField(path,{path=it.take(220);source=null;result=null},label={Text("Existing image path")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Decode image",path.isNotBlank()){
        val selected=advancedAssetPath(path,advancedImageExtensions)
        authorize(ChatTool.READ,"Decode a selected project raster image locally.")
        val bytes=withContext(Dispatchers.IO){advancedAssetRead(storage,selected)}
        source=withContext(Dispatchers.Default){AdvancedRaster(selected,contentId(bytes),bytes.size,decodeAdvancedRaster(bytes))}
        result=null
        "Image decoded."
    }
    source?.let{original->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f)){
                Text("Original",style=MaterialTheme.typography.labelLarge)
                Image(original.bitmap.asImageBitmap(),"Original image",Modifier.fillMaxWidth().height(132.dp))
                Note("${original.bitmap.width} × ${original.bitmap.height} · ${original.size} bytes")
            }
            result?.let{candidate->
                Column(Modifier.weight(1f)){
                    Text("Candidate",style=MaterialTheme.typography.labelLarge)
                    Image(candidate.bitmap.asImageBitmap(),"Converted image",Modifier.fillMaxWidth().height(132.dp))
                    Note("${candidate.bitmap.width} × ${candidate.bitmap.height} · ${candidate.bytes.size} bytes")
                    val saving=original.size-candidate.bytes.size
                    Text(if(saving>=0)"$saving bytes saved" else "${-saving} bytes larger")
                }
            }
        }
        choices(listOf("png","jpg","webp"),format){format=it;result=null}
        Text("Quality $quality"+if(format=="png")" (lossless; quality ignored)" else "")
        Slider(quality.toFloat(),{quality=it.toInt();result=null},valueRange=10f..100f,enabled=idle)
        OutlinedTextField(size,{size=it.filter(Char::isDigit).take(4);result=null},label={Text("Maximum output edge (pixels)")},enabled=idle,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(target,{target=it.take(220);result=null},label={Text("New .$format output path")},enabled=idle,modifier=Modifier.fillMaxWidth())
        task("Generate conversion preview",target.isNotBlank()){
            val output=advancedAssetPath(target,setOf(format))
            require(withContext(Dispatchers.IO){!storage.exists(output)}){"Output exists"}
            val edge=requireNotNull(size.toIntOrNull())
            result=withContext(Dispatchers.Default){
                val bytes=advancedRasterConvert(original.bitmap,format,quality,edge)
                AdvancedRasterResult(output,bytes,decodeAdvancedRaster(bytes))
            }
            "Candidate ready; no file saved."
        }
        result?.let{candidate->
            task("Review and export image"){
                requireAssetArchitectEdit()
                require(result===candidate&&source===original)
                check(!dirty()&&!pending&&mission==null){"Save drafts and finish active mission before exporting assets."}
                check(gate.review("Export a new image?",candidate.target+"\n${candidate.bytes.size} bytes · SHA-256 "+contentId(candidate.bytes)+"\nOriginal remains unchanged.","Export"))
                authorize(ChatTool.CREATE,"Create verified new raster output: "+candidate.target)
                requireAssetArchitectEdit()
                withGuardedLocalMutation {
                    withContext(NonCancellable+Dispatchers.IO){
                        require(contentId(advancedAssetRead(storage,original.path))==original.digest){"Original changed; decode again"}
                        ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(candidate.target))
                        advancedAssetExport(storage,candidate.target,candidate.bytes)
                    }
                }
                refresh(mapOf(candidate.target to ActivityKind.CREATED))
                result=null
                "Verified exported ${candidate.target}"
            }
        }
    }
}

private data class AstraFontInspection(val face:Typeface,val coverage:AdvancedFontCoverage,val sample:String)
@Composable
private fun Bench.advancedFontLab(){
    var path by remember{mutableStateOf("")}
    var sample by remember{mutableStateOf("AstraCode · Aa 0123 Ω Ж 中 हिन्दी")}
    var inspection by remember{mutableStateOf<AstraFontInspection?>(null)}
    Note("Inspect a local TTF/OTF font with Android's font renderer. Unicode cmap 4/12 coverage is parsed directly from the chosen font. Preview shaping may still use Android fallback for missing glyphs.")
    OutlinedTextField(path,{path=it.take(220);inspection=null},label={Text("Font path (.ttf or .otf)")},enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(sample,{sample=it.take(140);inspection=null},label={Text("Sample characters")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Inspect font",path.isNotBlank()&&sample.isNotEmpty()){
        val selected=advancedAssetPath(path,setOf("ttf","otf"))
        authorize(ChatTool.READ,"Load a selected local font.")
        val text=sample
        inspection=withContext(Dispatchers.IO){
            val bytes=advancedAssetRead(storage,selected)
            require(bytes.size>=12&&(bytes.copyOfRange(0,4).contentEquals(byteArrayOf(0,1,0,0))||bytes.copyOfRange(0,4).toString(Charsets.US_ASCII) in setOf("OTTO","true"))){"Unsupported sfnt font"}
            val coverage=advancedFontCoverage(bytes,text)
            val file=File.createTempFile("astra-font-",".tmp",app.cacheDir)
            try{
                file.writeBytes(bytes)
                val face=requireNotNull(Typeface.Builder(file).build())
                AstraFontInspection(face,coverage,text)
            }finally{file.delete()}
        }
        "Local font inspected."
    }
    inspection?.let{value->
        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
            val fg=android.graphics.Color.parseColor("#F2EFDD")
            Canvas(Modifier.fillMaxWidth().height(128.dp).background(Color(0xff24332e)).testTag("advanced-font-preview")){
                drawIntoCanvas{canvas->
                    val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{typeface=value.face;textSize=24.dp.toPx();color=fg}
                    canvas.nativeCanvas.drawText(value.sample.take(38),12.dp.toPx(),50.dp.toPx(),paint)
                    canvas.nativeCanvas.drawText(value.sample.drop(38).take(38),12.dp.toPx(),94.dp.toPx(),paint)
                }
            }
        }
        Text("Sample mappings: ${value.coverage.sampleMapped} / ${value.coverage.sampleTotal}")
        Note("Unicode cmap format ${value.coverage.format} · ${value.coverage.totalMapped} mapped scalar values · ${value.coverage.glyphCount} glyph slots")
    }
}

@Composable
private fun Bench.advancedPalettePanel(){
    var mode by remember{mutableStateOf("Palette")}
    var values by remember{mutableStateOf("#233E38\n#43BEA4\n#CF8959\n#FAF2DE")}
    var start by remember{mutableStateOf("#233E38")}
    var end by remember{mutableStateOf("#43BEA4")}
    var angle by remember{mutableIntStateOf(0)}
    var prefix by remember{mutableStateOf("workbench")}
    var path by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf<Pair<String,String>?>(null)}
    choices(listOf("Palette","Gradient"),mode){mode=it;preview=null}
    if(mode=="Palette"){
        OutlinedTextField(values,{values=it.take(200);preview=null},label={Text("2–8 colors, one #RRGGBB per line")},enabled=idle,minLines=2,modifier=Modifier.fillMaxWidth())
        val swatches=values.lines().filter{it.isNotBlank()}.take(8).mapNotNull{runCatching{it to assetColor(it)}.getOrNull()}
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
            swatches.forEach{(hex,c)->
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Box(Modifier.size(50.dp,28.dp).background(c,RoundedCornerShape(6.dp)))
                    Text(hex)
                }
            }
        }
        OutlinedTextField(prefix,{prefix=it.take(32);preview=null},label={Text("Color resource name prefix")},enabled=idle,modifier=Modifier.fillMaxWidth())
    }else{
        OutlinedTextField(start,{start=it.take(9);preview=null},label={Text("Start color")},enabled=idle,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(end,{end=it.take(9);preview=null},label={Text("End color")},enabled=idle,modifier=Modifier.fillMaxWidth())
        choices((0..315 step 45).map{it.toString()},angle.toString()){angle=it.toInt();preview=null}
        val colors=remember(start,end){runCatching{listOf(assetColor(start),assetColor(end))}.getOrNull()}
        Canvas(Modifier.fillMaxWidth().height(100.dp).testTag("advanced-gradient-preview")){
            if(colors!=null){
                val rad=angle*Math.PI/180
                val dx=kotlin.math.cos(rad).toFloat()*size.width/2
                val dy=-kotlin.math.sin(rad).toFloat()*size.height/2
                val center=androidx.compose.ui.geometry.Offset(size.width/2,size.height/2)
                val direction=androidx.compose.ui.geometry.Offset(dx,dy)
                drawRect(Brush.linearGradient(colors,center-direction,center+direction))
            }
        }
    }
    OutlinedTextField(path,{path=it.take(220);preview=null},label={Text(if(mode=="Palette")"New res/values XML path" else "New res/drawable XML path")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Prepare resource XML",path.isNotBlank()){
        val target=advancedAssetPath(path,setOf("xml"))
        val folder=if(mode=="Palette")"values" else "drawable"
        require(Regex("""(?:[^/]+/)*res/$folder/[a-z][a-z0-9_]*\.xml""").matches(target))
        require(withContext(Dispatchers.IO){!storage.exists(target)}){"Output exists"}
        preview=target to if(mode=="Palette")advancedPaletteXml(values.lines().filter{it.isNotBlank()},prefix) else advancedGradientXml(start,end,angle)
        "Resource ready."
    }
    preview?.let{(target,xml)->
        SelectionContainer{Text(xml)}
        task("Review and create resource"){
            requireAssetArchitectEdit()
            require(preview==(target to xml))
            check(gate.review("Create resource?",target+"\n"+xml,"Create"))
            requireAssetArchitectEdit()
            makeFiles(mapOf(target to xml));preview=null
            "Created $target"
        }
    }
}


internal suspend fun DevelopmentRun.runAdvancedUnusedLint():AdvancedLintReceipt {
    requireAssetArchitectEdit()
    require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
    check(!dirty()&&!pending&&mission==null){"Save drafts and clear current mission before checking assets."}
    authorize(ChatTool.READ,"Fingerprint private project inputs and read generated Android lint XML.")
    val root=projectRoot()
    val operation=currentCoroutineContext()
    suspend fun fingerprint()=withContext(Dispatchers.IO){advancedLintInputFingerprint(root){operation.ensureActive()}}
    val before=fingerprint()
    val requirements=withContext(Dispatchers.IO){pocketProjectRequirements(PocketTarget.ANDROID,projectSources(storage))}
    val (version,sdk)=requirements
    val settings=benchSettings.filterKeys{it in pocketToolKeys}
    require(settings.values.all{it==cleaned(it)})
    val d='$'
    val script=envScript(settings)+pocketGradleChooser(version)+"""
set -eu
test -f app/build.gradle.kts || test -f app/build.gradle
test -f "${d}{ANDROID_HOME:?Android SDK absent}/platforms/android-$sdk/android.jar"
command -v javac >/dev/null
if [ -x "${d}{PREFIX:-}/bin/aapt2" ]; then
  sh "${d}astra_gradle" --offline --no-daemon --rerun-tasks --no-build-cache --max-workers=2 --console=plain -Pandroid.aapt2FromMavenOverride="${d}PREFIX/bin/aapt2" :app:lintDebug
else
  sh "${d}astra_gradle" --offline --no-daemon --rerun-tasks --no-build-cache --max-workers=2 --console=plain :app:lintDebug
fi
printf 'ASTRA_UNUSED_LINT_OK\n'
"""
    val archived=withContext(Dispatchers.IO){
        if(storage.exists(ADVANCED_LINT_REPORT)){
            advancedLintReportRead(storage).let{contentId(it)}
        }else null
    }
    val archivePath=archived?.let{"app/build/reports/lint-results-debug-before-"+java.util.UUID.randomUUID()+".xml"}
    require(fingerprint()==before){"Project inputs changed before review."}
    check(gate.review("Run Android lint for unused assets?",
        script+"\nOnly trusted single app module Debug setup with a locally available SDK/cached Gradle/dependencies. Existing report "+
            (archivePath?.let{"will be moved safely to $it (preserved)."}?:"is absent.")+
            " This is a local lint run; trusted project build scripts can run arbitrary code, including network access. Use airplane mode for strict disconnection. No resource will be removed by this check.","Run reviewed lint"))
    require(fingerprint()==before){"Project inputs changed during review."}
    requireAssetArchitectEdit()
    withGuardedLocalMutation {
        withContext(NonCancellable+Dispatchers.IO){
            WorkspaceSafety.withPathLocks(storage,listOf(ADVANCED_LINT_REPORT)+listOfNotNull(archivePath)){
                if(archivePath!=null){
                    require(contentId(advancedLintReportRead(storage))==archived&&!storage.exists(archivePath)){"Existing report changed"}
                    storage.move(ADVANCED_LINT_REPORT,archivePath,false)
                    require(contentId(storage.readBytes(archivePath))==archived){"Previous report archive not verified"}
                }
                require(!storage.exists(ADVANCED_LINT_REPORT)){"Report path is not fresh"}
            }
        }
    }
    val started=System.currentTimeMillis()
    requireAssetArchitectEdit()
    val execution=command(script,privateOutput=true)
    require(execution.ok&&execution.text.lineSequence().any{it.trim()=="ASTRA_UNUSED_LINT_OK"}){"Lint did not report success; inspect local build diagnostics and offline toolchain."}
    val receipt=withContext(Dispatchers.IO){
        freshFile(root,ADVANCED_LINT_REPORT,started)
        val xml=advancedLintReportRead(storage)
        advancedLintReceipt(storage,root,before,xml,archivePath){operation.ensureActive()}
    }
    return receipt
}

private data class AssetReferenceScan(val path:String,val references:List<AdvancedAssetReference>,val fingerprint:String,val digest:String,val scanned:Int)
@Composable
private fun Bench.advancedReferencePanel(access:ChatAccess){
    var path by remember{mutableStateOf("")}
    var result by remember{mutableStateOf<AssetReferenceScan?>(null)}
    var assets by remember{mutableStateOf<List<String>>(emptyList())}
    var lint by remember{mutableStateOf<AdvancedLintReceipt?>(null)}
    Note("Locate literal Android resource IDs and filename/path mentions in bounded saved text. Dynamic lookup, generated code and unsupported sources may refer to any asset; absence is a candidate, never proof of non-use.")
    task("List saved assets"){
        authorize(ChatTool.READ,"List eligible private project asset paths.")
        assets=withContext(Dispatchers.IO){
            requireNotNull(chatSnapshot(storage)).keys.filter{p->
                runCatching{advancedAssetPath(p)}.isSuccess &&
                    (!p.endsWith(".xml")||"/res/drawable" in "/$p"||"/res/mipmap" in "/$p")
            }.sorted().take(120)
        }
        "${assets.size} candidate asset paths (display capped at 120)."
    }
    assets.take(24).forEach{item->TextButton({path=item;result=null},enabled=idle){Text(item)}}
    OutlinedTextField(path,{path=it.take(220);result=null},label={Text("Exact asset path")},enabled=idle,modifier=Modifier.fillMaxWidth())
    task("Find references",path.isNotBlank()){
        val selected=advancedAssetPath(path)
        authorize(ChatTool.READ,"Scan bounded saved source for references to the selected asset.")
        val (files,hash)=withContext(Dispatchers.IO){projectSources(storage) to contentId(advancedAssetRead(storage,selected))}
        val refs=withContext(Dispatchers.Default){advancedAssetReferences(selected,files)}
        result=AssetReferenceScan(selected,refs,sourceFingerprint(files),hash,files.size)
        "${refs.size} literal reference candidates in ${files.size} scanned files (up to 160)."
    }
    SectionHeading("Android lint removal evidence")
    Note("Run a fresh local :app:lintDebug with a prepared compatible SDK and cached Gradle. Only exact single-file UnusedResources findings for supported main res assets enter the removal list; alternate-resource groups, XML containers, generated assets and unsupported report paths are excluded. Dynamic use and other variants still require independent review.")
    task("Run offline unused-resource lint"){
        lint=null;result=null
        val verified=runAdvancedUnusedLint()
        lint=verified
        "${verified.assets.size} supported single-file candidates reported by successful Debug lint. Input SHA-256 ${verified.inputs.digest} · Report SHA-256 ${verified.reportDigest}."+
            if(verified.previousReport!=null)" Prior report preserved at "+verified.previousReport else ""
    }
    lint?.let{receipt->
        Text("${receipt.assets.size} lint-reported assets",style=MaterialTheme.typography.titleMedium)
        Note("Inputs: "+receipt.inputs.digest.take(12)+" · report: "+receipt.reportDigest.take(12))
        receipt.assets.keys.take(120).forEach{candidate->
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(candidate,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                TextButton({path=candidate;result=null},enabled=idle){Text("Inspect")}
            }
        }
        if(receipt.assets.size>120)Note("Showing 120 findings; enter a candidate path exactly to inspect other entries.")
        if(receipt.assets.isEmpty())Note("No supported unused-file candidates in the fresh selected report; this is not proof all assets are used.")
    }
    result?.let{scan->
        Text("${scan.references.size} observed candidates · ${scan.scanned} source files",style=MaterialTheme.typography.titleMedium)
        scan.references.take(50).forEach{ref->
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(ref.path+":"+ref.line+":"+ref.column+"\n"+ref.evidence,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                TextButton({access.jump?.invoke(ref.path,ref.line)},enabled=idle&&access.jump!=null){Text("Open")}
            }
        }
        if(scan.references.isEmpty()){
            Note("No literal reference found in scanned sources. Removal still needs fresh selected lint evidence.")
            val receipt=lint
            if(receipt!=null&&receipt.assets[scan.path]==scan.digest){
                task("Review lint-reported candidate removal"){
                    requireAssetArchitectEdit()
                    check(!dirty()&&!pending&&mission==null)
                    val root=projectRoot()
                    val operation=currentCoroutineContext()
                    check(gate.review("Move this lint-reported candidate to project Trash?",scan.path+
                        "\nSuccessful Debug lint reported this exact asset against matched saved inputs, and no literal use was found in the additional bounded scan. Dynamic, generated and other-variant references may exist. Independently verify actual non-use; rerun build and tests after removing. Project Trash is recoverable.","Move to Trash"))
                    authorize(ChatTool.DELETE,"Move only reviewed lint-reported asset candidate to Trash: "+scan.path)
                    requireAssetArchitectEdit()
                    withGuardedLocalMutation {
                        withContext(NonCancellable+Dispatchers.IO){
                            val bytes=verifyAdvancedLintRemoval(storage,root,receipt,scan.path){operation.ensureActive()}
                            require(contentId(bytes)==scan.digest&&sourceFingerprint(projectSources(storage))==scan.fingerprint){"Asset or source changed; rerun scans"}
                            ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(scan.path))
                            WorkspaceSafety.moveToTrash(storage,scan.path,expectedBytes=bytes)
                            check(!storage.exists(scan.path))
                        }
                    }
                    refresh(mapOf(scan.path to ActivityKind.DELETED));result=null;lint=null
                    "Moved selected verified lint-reported candidate to project Trash. Re-run lint and tests; all prior evidence is now stale."
                }
            }
        }else Note("A literal candidate reference exists; automated cleanup is not offered even if lint reported non-use.")
    }
}
