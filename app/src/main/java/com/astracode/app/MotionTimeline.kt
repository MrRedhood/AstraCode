package com.astracode.app

import java.util.Locale

internal data class MotionFrame(val at:Int,val opacity:Int,val scale:Int,val rotation:Int) {
    init {
        require(at in 0..100 && opacity in 0..100 && scale in 50..150 && rotation in -180..180)
    }
}
internal data class MotionSample(val opacity:Float,val scale:Float,val rotation:Float)

internal data class MotionDraft(val name:String="astra_motion",val duration:Int=1000,
    val frames:List<MotionFrame> = listOf(MotionFrame(0,0,80,-15),MotionFrame(100,100,100,0))) {
    init {
        require(name.matches(Regex("[a-z][a-z0-9_]{0,39}")) && duration in 200..5000)
        require(frames.size in 2..12 && frames.first().at==0 && frames.last().at==100 &&
            frames.zipWithNext().all { (a,b)->a.at<b.at })
    }
    fun sample(at:Float):MotionSample {
        val p=at.coerceIn(0f,100f)
        val right=frames.indexOfFirst { it.at>=p }.coerceAtLeast(1)
        val a=frames[right-1];val b=frames[right]
        val f=(p-a.at)/(b.at-a.at)
        fun mix(x:Int,y:Int)=x+(y-x)*f
        return MotionSample(mix(a.opacity,b.opacity)/100f,mix(a.scale,b.scale)/100f,mix(a.rotation,b.rotation))
    }
    fun save()=mapOf("version" to "1","name" to name,"duration" to duration.toString(),
        "frames" to frames.joinToString(";"){ "${it.at},${it.opacity},${it.scale},${it.rotation}" })
    companion object {
        fun restore(data:Map<String,String>):MotionDraft? {
            if(data.isEmpty())return null
            require(data["version"]=="1" && data.getValue("frames").length<=400)
            val frames=data.getValue("frames").split(';').map { row ->
                val parts=row.split(',').map(String::toInt);require(parts.size==4)
                MotionFrame(parts[0],parts[1],parts[2],parts[3])
            }
            return MotionDraft(data.getValue("name"),data.getValue("duration").toInt(),frames)
        }
    }
}
internal fun motionDecimal(percent:Int)=String.format(Locale.ROOT,"%.2f",percent/100.0)
internal fun MotionDraft.androidAnimator():String=buildString {
    append("""<?xml version="1.0" encoding="utf-8"?>
<objectAnimator xmlns:android="http://schemas.android.com/apk/res/android"
    android:duration="$duration" android:interpolator="@android:interpolator/linear">
""")
    for(property in listOf("alpha","scaleX","scaleY","rotation")) {
        append("    <propertyValuesHolder android:propertyName=\"$property\" android:valueType=\"floatType\">\n")
        for(frame in frames) {
            val value=when(property) {
                "alpha"->motionDecimal(frame.opacity)
                "rotation"->frame.rotation.toString()+".0"
                else->motionDecimal(frame.scale)
            }
            append("        <keyframe android:fraction=\"${motionDecimal(frame.at)}\" android:value=\"$value\" />\n")
        }
        append("    </propertyValuesHolder>\n")
    }
    append("</objectAnimator>\n")
}
internal fun MotionDraft.cssAnimation():String=buildString {
    append("@keyframes $name {\n")
    for(frame in frames) {
        append("    ${frame.at}% { opacity: ${motionDecimal(frame.opacity)}; transform: rotate(${frame.rotation}deg) scale(${motionDecimal(frame.scale)}); }\n")
    }
    append("}\n.$name { animation: $name ${duration}ms linear both; }\n")
    append("@media (prefers-reduced-motion: reduce) { .$name { animation-duration: 1ms; } }\n")
}
