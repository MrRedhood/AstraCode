package com.astracode.app

import android.graphics.Bitmap
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.*

internal data class RemotePixel(val x:Int,val y:Int)
internal fun remotePixel(x:Float,y:Float,viewWidth:Int,viewHeight:Int,screenWidth:Int,screenHeight:Int):RemotePixel {
    require(viewWidth>0 && viewHeight>0 && screenWidth in 1..16000 && screenHeight in 1..16000)
    require(x.isFinite() && y.isFinite() && x in 0f..viewWidth.toFloat() && y in 0f..viewHeight.toFloat())
    return RemotePixel((x/viewWidth*screenWidth).toInt().coerceIn(0,screenWidth-1),(y/viewHeight*screenHeight).toInt().coerceIn(0,screenHeight-1))
}
internal data class RemoteFrame(val serial:String,val appId:String,val width:Int,val height:Int,val sha:String,val captured:Long,val bitmap:Bitmap)
internal fun emulatorGuard(serial:String):String {
    val adb=adbPrefix(serial)
    return """( $adb shell getprop ro.kernel.qemu | tr -d '\r' | grep -qx 1 || $adb shell getprop ro.boot.qemu | tr -d '\r' | grep -qx 1 )"""
}
internal fun remoteInputCommand(serial:String,appId:String,width:Int,height:Int,from:RemotePixel,to:RemotePixel?=null):String {
    val adb=adbPrefix(serial)
    checkedPackage(appId)
    require(width in 1..16000 && height in 1..16000 && from.x in 0 until width && from.y in 0 until height)
    if(to!=null)require(to.x in 0 until width && to.y in 0 until height)
    val input=if(to==null)"tap "+from.x+" "+from.y else "swipe "+from.x+" "+from.y+" "+to.x+" "+to.y+" 350"
    return emulatorGuard(serial)+" && "+focusGuard(adb,appId)+" && "+adb+" shell input "+input
}
internal suspend fun DevelopmentRun.captureRemoteFrame(serial:String,appId:String):RemoteFrame {
    val adb=adbPrefix(serial);checkedPackage(appId)
    val root=projectRoot()
    val dir=File(root,"build/astracode")
    var temp:File?=null
    val start=System.currentTimeMillis()
    try {
        withContext(Dispatchers.IO){
            require(dir.canonicalFile==dir.absoluteFile && dir.path.startsWith(root.path+File.separator))
            require(dir.mkdirs() || dir.isDirectory)
            temp=File.createTempFile("remote-emulator-",".png",dir)
        }
        val file=requireNotNull(temp)
        val relative=file.relativeTo(root).invariantSeparatorsPath
        checkedOutput(relative)
        val script=emulatorGuard(serial)+" && "+focusGuard(adb,appId)+" && "+adb+" exec-out screencap -p > "+shellQuote(relative)+
            " && "+focusGuard(adb,appId)
        check(command(script,privateOutput=true).ok) {"Select an authorized emulator with the intended test app in foreground."}
        return withContext(Dispatchers.IO) {
            val valid=freshFile(root,relative,start)
            require(valid.length() in 1..(8L*1024*1024))
            val png=valid.readBytes();requireFigmaPng(png)
            try {
                val header=ByteBuffer.wrap(png)
                RemoteFrame(serial,appId,header.getInt(16),header.getInt(20),contentId(png),SystemClock.elapsedRealtime(),sampledImage{png.inputStream()})
            }finally{png.fill(0)}
        }
    }finally{withContext(NonCancellable+Dispatchers.IO){temp?.delete()}}
}
internal data class RemoteInputResult(val frame:RemoteFrame?,val message:String)
internal suspend fun DevelopmentRun.remoteEmulatorInput(frame:RemoteFrame,from:RemotePixel,to:RemotePixel?=null):RemoteInputResult {
    require(SystemClock.elapsedRealtime()-frame.captured in 0..60000){"Frame stale. Refresh and select again."}
    val commandLine=remoteInputCommand(frame.serial,frame.appId,frame.width,frame.height,from,to)
    check(gate.review(if(to==null)"Tap authorized emulator?" else "Swipe authorized emulator?",
        frame.serial+" · "+frame.appId+"\nFrame SHA "+frame.sha+" · "+frame.width+" × "+frame.height+
            "\nExact input: "+from.x+","+from.y+(to?.let{" → "+it.x+","+it.y}?:"")+
            "\nThis may change test-app UI/data. Recheck foreground, emulator identity and screenshot before sending.","Send test input"))
    val fresh=captureRemoteFrame(frame.serial,frame.appId)
    if(fresh.width!=frame.width || fresh.height!=frame.height || fresh.sha!=frame.sha)return RemoteInputResult(fresh,"Screen changed; no input sent. Select on refreshed frame.")
    check(command(commandLine,privateOutput=true).ok){"Input command failed or target changed; inspect before retrying."}
    val next=try{captureRemoteFrame(frame.serial,frame.appId)}catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){null}
    return RemoteInputResult(next,if(next==null)"Input command exited successfully; updated frame unavailable. Check foreground app before further input." else "Input command exited successfully; refreshed actual emulator frame.")
}
