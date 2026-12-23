package com.astracode.app

import kotlin.math.pow

internal data class CanvasAccessIssue(val id:Int,val reason:String)
internal data class CanvasAccessMeasure(val width:Float,val height:Float)
internal fun canvasContrast(fg:Int,bg:Int):Double{
    fun light(c:Int):Double{
        fun linear(v:Int):Double{val x=v/255.0;return if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)}
        return .2126*linear(c shr 16 and 255)+.7152*linear(c shr 8 and 255)+.0722*linear(c and 255)
    }
    val a=light(fg);val b=light(bg)
    return (maxOf(a,b)+.05)/(minOf(a,b)+.05)
}
internal fun canvasAccessIssues(items:List<CanvasItem>,sizes:Map<Int,CanvasAccessMeasure>,normal:Double,button:Double):List<CanvasAccessIssue>{
    require(normal.isFinite() && button.isFinite())
    return items.flatMap{item->buildList{
        val control=item.kind in setOf(CanvasKind.INPUT,CanvasKind.BUTTON,CanvasKind.CHECK,CanvasKind.SWITCH)
        if(control && item.label.isBlank())add(CanvasAccessIssue(item.id,"Missing visible control label"))
        val size=sizes[item.id]
        if(control && size!=null && (size.width<48f || size.height<48f))add(CanvasAccessIssue(item.id,"Measured control row under 48 dp"))
        if(item.kind!=CanvasKind.SPACE && item.label.isNotBlank()){
            val ratio=if(item.kind==CanvasKind.BUTTON)button else normal
            val threshold=if(item.kind==CanvasKind.TITLE)3.0 else 4.5
            if(ratio<threshold)add(CanvasAccessIssue(item.id,"Preview label contrast below "+threshold+":1"))
        }
    }}
}
