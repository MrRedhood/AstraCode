package com.astracode.app

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import java.io.File
import java.nio.ByteBuffer
import java.util.Base64
import kotlinx.coroutines.*

private const val GridWidth=96
private const val GridHeight=128
private const val GridBytes=GridWidth*GridHeight*3
private const val VisualBaselineSlot="device-visual-baseline"

internal data class DeviceVisualSample(val serial:String,val pkg:String,val width:Int,val height:Int,val sha:String,val taken:Long,val grid:List<Int>){
    init{
        adbPrefix(serial);checkedPackage(pkg)
        require(width in 1..16000 && height in 1..16000 && sha.matches(Regex("[a-f0-9]{64}")) && taken>0)
        require(grid.size==GridBytes && grid.all{it in 0..255})
    }
    fun encode():Map<String,String> = mapOf("serial" to serial,"pkg" to pkg,"width" to width.toString(),"height" to height.toString(),"sha" to sha,"taken" to taken.toString(),"rgb" to Base64.getEncoder().encodeToString(grid.map(Int::toByte).toByteArray()))
    companion object{
        fun restore(fields:Map<String,String>):DeviceVisualSample?{
            if(fields.isEmpty())return null
            require(fields.keys==setOf("serial","pkg","width","height","sha","taken","rgb"))
            val rgb=fields.getValue("rgb");require(rgb.length==(GridBytes/3)*4)
            return DeviceVisualSample(fields.getValue("serial"),fields.getValue("pkg"),fields.getValue("width").toInt(),fields.getValue("height").toInt(),fields.getValue("sha"),fields.getValue("taken").toLong(),Base64.getDecoder().decode(rgb).map{it.toInt() and 255})
        }
    }
    fun thumbnail():Bitmap{
        val pixels=IntArray(GridWidth*GridHeight){i->(0xff shl 24) or (grid[i*3] shl 16) or (grid[i*3+1] shl 8) or grid[i*3+2]}
        return Bitmap.createBitmap(pixels,GridWidth,GridHeight,Bitmap.Config.ARGB_8888)
    }
}
internal data class DeviceVisualComparison(val changedBasisPoints:Int,val meanChannelBasisPoints:Int,val allowedBasisPoints:Int,val channelTolerance:Int){
    val passed get()=changedBasisPoints<=allowedBasisPoints
}
internal fun compareDeviceVisual(reference:DeviceVisualSample,actual:DeviceVisualSample,channelTolerance:Int,allowedBasisPoints:Int):DeviceVisualComparison{
    require(reference.serial==actual.serial && reference.pkg==actual.pkg){"Select the baseline's exact device and app."}
    require(reference.width==actual.width && reference.height==actual.height){"Screen dimensions changed. Match size/orientation; no visual comparison recorded."}
    require(channelTolerance in 0..100 && allowedBasisPoints in 0..10000)
    var changed=0L;var total=0L
    for(i in 0 until GridBytes step 3){
        val differences=(i..i+2).map{ kotlin.math.abs(reference.grid[it]-actual.grid[it]) }
        total+=differences.sum()
        if(differences.maxOrNull()!!>channelTolerance)changed++
    }
    val pixels=GridWidth*GridHeight
    return DeviceVisualComparison(((changed*10000+pixels-1)/pixels).toInt(),(total*10000/(GridBytes*255L)).toInt(),allowedBasisPoints,channelTolerance)
}
internal fun deviceVisualCommand(serial:String,pkg:String,relative:String):String{
    val adb=adbPrefix(serial)
    require(relative.matches(Regex("build/astracode/visual-[A-Za-z0-9_-]+[.]png")))
    checkedOutput(relative)
    val focus=focusGuard(adb,pkg)
    return "$focus && $adb exec-out screencap -p > "+shellQuote(relative)+" && $focus"
}
internal suspend fun DevelopmentRun.readDeviceVisualBaseline():DeviceVisualSample?=withContext(Dispatchers.IO){DeviceVisualSample.restore(records.read(VisualBaselineSlot))}
internal suspend fun DevelopmentRun.captureDeviceVisual(serial:String,pkg:String):DeviceVisualSample{
    val root=projectRoot()
    val dir=File(root,"build/astracode")
    var temp:File?=null
    val start=System.currentTimeMillis()
    try{
        withContext(Dispatchers.IO){
            require(dir.canonicalFile==dir.absoluteFile && dir.path.startsWith(root.path+File.separator))
            require(dir.mkdirs() || dir.isDirectory)
            temp=File.createTempFile("visual-",".png",dir)
        }
        val relative=requireNotNull(temp).relativeTo(root).invariantSeparatorsPath
        check(command(deviceVisualCommand(serial,pkg,relative),privateOutput=true).ok){"Selected app must stay in foreground on the selected authorized device."}
        return withContext(Dispatchers.IO){
            val pngFile=freshFile(root,relative,start)
            require(pngFile.length() in 1..(8L*1024*1024))
            val png=pngFile.readBytes()
            try{
                requireFigmaPng(png)
                val header=ByteBuffer.wrap(png)
                val width=header.getInt(16);val height=header.getInt(20)
                val sampled=sampledImage{png.inputStream()}
                try{
                    val rgb=ArrayList<Int>(GridBytes)
                    for(y in 0 until GridHeight)for(x in 0 until GridWidth){
                        val pixel=sampled.getPixel(x*sampled.width/GridWidth,y*sampled.height/GridHeight)
                        rgb.add(pixel shr 16 and 255);rgb.add(pixel shr 8 and 255);rgb.add(pixel and 255)
                    }
                    DeviceVisualSample(serial,pkg,width,height,contentId(png),System.currentTimeMillis(),rgb)
                }finally{sampled.recycle()}
            }finally{png.fill(0)}
        }
    }finally{withContext(NonCancellable+Dispatchers.IO){temp?.delete()}}
}
@Composable
internal fun Bench.deviceVisualPanel(serial:String,pkg:String,ready:Boolean){
    var stored by remember(run.workspace){mutableStateOf<DeviceVisualSample?>(null)}
    var baselineError by remember(run.workspace){mutableStateOf(false)}
    var current by remember(serial,pkg){mutableStateOf<DeviceVisualSample?>(null)}
    var comparison by remember(serial,pkg){mutableStateOf<DeviceVisualComparison?>(null)}
    var tolerance by remember{mutableIntStateOf(12)}
    var percent by remember{mutableIntStateOf(2)}
    val baseline=stored?.takeIf{it.serial==serial && it.pkg==pkg}
    LaunchedEffect(run.workspace){
        try{stored=withContext(Dispatchers.IO){DeviceVisualSample.restore(run.records.read(VisualBaselineSlot))}}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){baselineError=true}
    }
    Note("AstraLab visual regression: capture the selected foreground test app through ADB, review a private reduced screenshot and pin a baseline. Then compare a new live screenshot against the same device, app, size and orientation. No AI account or upload. A sampled comparison is not an exhaustive pixel-perfect proof; use static, non-sensitive test screens and hide notifications.")
    if(baselineError)Note("Saved baseline could not be opened. Explicitly erase it or pin a new reviewed sample.")
    Text("Channel tolerance: "+tolerance+" / 255")
    Slider(tolerance.toFloat(),{tolerance=it.toInt();comparison=null},valueRange=0f..100f,steps=99,enabled=idle)
    Text("Maximum changed sample points: "+percent+"%")
    Slider(percent.toFloat(),{percent=it.toInt();comparison=null},valueRange=0f..100f,steps=99,enabled=idle)
    operatingTask(AstraSystem.LAB,"Capture foreground test screenshot",ready){
        require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
        check(gate.review("Capture selected test app?","Read a screenshot from "+serial+" · "+pkg+". Keep test data only visible. The original PNG is held temporarily and deleted; a reduced private preview stays in this session. No upload, no taps.","Capture screenshot"))
        current=run.captureDeviceVisual(serial,pkg);comparison=null
        "Fresh device screenshot captured · "+requireNotNull(current).sha.take(16)
    }
    current?.let{image->
        SectionHeading("Latest live sample")
        VisualSampleThumbnail(image)
        Text(image.width.toString()+" × "+image.height+" · SHA "+image.sha.take(16))
        operatingTask(AstraSystem.LAB,"Pin reviewed visual baseline",ready){
            require(ChatTool.READ in enabled())
            check(gate.review("Save this private visual baseline?","Replace the previous workspace baseline with the visible reduced sample for "+serial+" · "+pkg+" · SHA "+image.sha+". No original screenshot stored. Encrypted app-private storage; you may erase it here.","Save baseline"))
            check(current==image)
            withContext(Dispatchers.IO){run.records.save(VisualBaselineSlot,image.encode())}
            stored=image;comparison=null;baselineError=false
            "Private screenshot baseline pinned. A later capture will compare against it."
        }
    }
    baseline?.let{reference->
        SectionHeading("Pinned visual baseline")
        VisualSampleThumbnail(reference)
        Text(reference.width.toString()+" × "+reference.height+" · SHA "+reference.sha.take(16))
        operatingTask(AstraSystem.LAB,"Capture and compare visual regression",ready){
            require(ChatTool.TERMINAL in enabled() && ChatTool.READ in enabled())
            val exactTolerance=tolerance;val exactPercent=percent
            check(gate.review("Capture and compare this test screen?","Selected "+serial+" · "+pkg+" · baseline SHA "+reference.sha+"\nChannel tolerance "+exactTolerance+"/255; maximum changed samples "+exactPercent+"%. No input or network model request.","Capture and compare"))
            val sample=run.captureDeviceVisual(serial,pkg)
            current=sample
            comparison=null
            val result=compareDeviceVisual(reference,sample,exactTolerance,exactPercent*100)
            comparison=result
            val receipt=mapOf("device" to serial,"app" to pkg,"baseline" to reference.sha,"actual" to sample.sha,"changed" to result.changedBasisPoints.toString(),"mean" to result.meanChannelBasisPoints.toString(),"allowed" to result.allowedBasisPoints.toString(),"tolerance" to result.channelTolerance.toString(),"passed" to result.passed.toString(),"time" to sample.taken.toString())
            withContext(Dispatchers.IO){run.records.save("device-visual-result",receipt)}
            check(result.passed){"Visual regression detected · "+result.changedBasisPoints/100.0+"% changed sampled pixels"}
            "Visual regression check passed · "+result.changedBasisPoints/100.0+"% changed sampled pixels"
        }
    }
    if(stored!=null || baselineError)operatingTask(AstraSystem.LAB,"Forget private visual baseline"){
        check(gate.review("Erase saved visual baseline and result?","Removes the encrypted reduced screenshot and its previous comparison receipt for this workspace. Project source and build files are unchanged.","Erase baseline"))
        withContext(Dispatchers.IO){run.records.save(VisualBaselineSlot,emptyMap());run.records.save("device-visual-result",emptyMap())}
        stored=null;comparison=null;baselineError=false
        "Saved visual baseline and comparison receipt erased."
    }
    if(stored!=null && baseline==null)Note("Pinned baseline belongs to another device/app; select that target or explicitly replace the workspace baseline.")
    comparison?.let{result->
        Note((if(result.passed)"Passed sampled visual check" else "Visual regression detected")+" · "+result.changedBasisPoints/100.0+"% changed · mean channel difference "+result.meanChannelBasisPoints/100.0+"% · allowed "+result.allowedBasisPoints/100.0+"% (tolerance "+result.channelTolerance+")")
    }
}
@Composable private fun VisualSampleThumbnail(sample:DeviceVisualSample){
    val bitmap=remember(sample){sample.thumbnail()}
    Image(bitmap.asImageBitmap(),contentDescription="Reduced private test screen sample",modifier=Modifier.fillMaxWidth().heightIn(max=228.dp))
}
