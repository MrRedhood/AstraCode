package com.astracode.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.PathParser
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal data class PreviewDevice(val id:String,val title:String,val width:Int,val height:Int,val density:Float){
    init{require(width in 240..1440&&height in 240..1600&&density in 1f..4f)}
}
internal val previewDevices=listOf(
    PreviewDevice("compact","Compact",320,640,2f),
    PreviewDevice("phone","Phone",390,844,3f),
    PreviewDevice("landscape","Landscape",844,390,3f),
    PreviewDevice("tablet","Tablet",800,1200,2f),
    PreviewDevice("desktop","Desktop",1280,800,1f)
)
internal data class PreviewProfile(val entry:String,val device:String,val dark:Boolean,val locale:String,val kind:String){
    fun encode()=mapOf("entry" to entry,"device" to device,"dark" to dark.toString(),"locale" to locale,"kind" to kind)
    companion object{
        fun decode(data:Map<String,String>):PreviewProfile?{
            if(data.isEmpty())return null
            require(data.keys==setOf("entry","device","dark","locale","kind"))
            val path=data.getValue("entry");val kind=data.getValue("kind")
            require(kind in setOf("Web","Android"))
            if(kind=="Web"){advancedPreviewPath(path);require(path.substringAfterLast('.').lowercase() in setOf("html","htm"))} else androidPreviewPath(path)
            val id=data.getValue("device");require(previewDevices.any{it.id==id})
            val dark=when(data.getValue("dark")){"true"->true;"false"->false;else->error("Invalid theme")}
            val locale=data.getValue("locale");require(locale.length<=35&&locale.all{it.isLetterOrDigit()||it=='-'})
            return PreviewProfile(path,id,dark,locale,kind)
        }
    }
}
internal const val advancedPreviewSlot="advanced-preview-profile-v1"
internal fun advancedPreviewPath(path:String):String{
    val checked=previewPath(path)
    require(checked.length<=300&&checked.none(Char::isISOControl)&&checked==cleaned(checked)&&!isSigningMaterial(checked))
    require(checked.split('/').none{it.lowercase() in setOf("credentials","secrets",".git","node_modules","build","vendor")})
    return checked
}
internal fun previewResourceAllowed(entry:String,file:String):Boolean{
    val base=advancedPreviewPath(entry).substringBeforeLast('/',"")
    val selected=advancedPreviewPath(file)
    return base.isEmpty()||selected.startsWith("$base/")
}
internal fun advancedPreviewResource(storage:WorkspaceStorage,entry:String,path:String):ByteArray{
    require(storage is FileManagementSystem){"Use a private project"}
    val file=advancedPreviewPath(path)
    require(previewResourceAllowed(entry,file)){"Only files under the selected preview directory are served"}
    require((findWorkspaceEntry(storage,file)?.sizeBytes?:-1L) in 0L..4L*1024L*1024L)
    return if(file.substringAfterLast('.').lowercase() in setOf("html","htm","css","js","mjs","svg")){
        requireNotNull(projectText(storage,file)).toByteArray()
    }else storage.readBytes(file).also{require(it.size<=4*1024*1024)}
}
internal fun themedPreviewDocument(html:String,dark:Boolean):String {
    require(html.toByteArray().size<=524288)
    // A local preview preference, not an emulation of Android UI mode or CSS media queries.
    val document=Jsoup.parse(html)
    document.outputSettings().prettyPrint(false)
    if(document.selectFirst("meta[name=viewport]")==null)
        document.head().prependElement("meta").attr("name","viewport").attr("content","width=device-width,initial-scale=1")
    document.head().prependElement("style").appendText(if(dark)
        ":root{color-scheme:dark;background:#161c20;color:#eaf1f3;} body{background-color:#161c20;color:#eaf1f3;}"
        else ":root{color-scheme:light;background:#ffffff;color:#192125;} body{background-color:#ffffff;color:#192125;}")
    return document.outerHtml()
}
internal val advancedPreviewConsoleExpressions=listOf("document.title","document.readyState","location.pathname","window.innerWidth","window.innerHeight","window.devicePixelRatio","document.body.childElementCount")
internal fun allowedPreviewExpression(expression:String):Boolean=
    expression in advancedPreviewConsoleExpressions || expression.length<=80&&expression.matches(Regex("""[0-9 .()+*/%\-]+"""))&&expression.any(Char::isDigit)
internal fun androidPreviewPath(path:String):String{
    val safe=com.astracode.app.storage.WorkspaceSafety.validatePath(path)
    require(safe.length<=300&&safe.none(Char::isISOControl)&&safe==cleaned(safe)&&isAiWorkspaceTextFile(safe))
    require(safe.matches(Regex("""(?:[^/]+/)*res/(?:layout|drawable)(?:-[A-Za-z0-9_-]+)?/[A-Za-z0-9_]+\.xml"""))){"Choose res/layout or res/drawable XML"}
    return safe
}
internal fun previewStrings(source:String):Map<String,String> =
    droidResourceFields(source).filter{it.kind=="string"}.associate{it.name to it.value}
internal fun localizedPreviewLabel(label:String,strings:Map<String,String>):String =
    if(label.startsWith("@string/"))strings[label.removePrefix("@string/")]?:label else label
internal fun previewStringPaths(layout:String,locale:String):Pair<String,String?>{
    androidPreviewPath(layout)
    val prefix=layout.substringBeforeLast('/').substringBeforeLast('/')
    require(locale.length<=35&&locale.all{it.isLetterOrDigit()||it=='-'})
    // Simple BCP47 language and region qualifiers supported. No automatic Android resource-resolution claim.
    val qualifier=locale.takeIf{it.isNotBlank()}?.let{
        val parts=it.split('-')
        require(parts.size in 1..2&&parts[0].matches(Regex("[a-z]{2,3}"))&&
            (parts.size==1||parts[1].matches(Regex("[A-Z]{2}")))){"Use a language or language-region, e.g. hi or en-US"}
        if(parts.size==1)parts[0] else parts[0]+"-r"+parts[1]
    }
    return "$prefix/values/strings.xml" to qualifier?.let{"$prefix/values-$it/strings.xml"}
}
private fun androidColor(value:String):Int{
    require(value.matches(Regex("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})"))){"Use a literal Android color"}
    val expanded=if(value.length in 4..5)"#"+value.drop(1).flatMap{listOf(it,it)}.joinToString("") else value
    return android.graphics.Color.parseColor(expanded)
}
internal fun androidDrawablePreview(source:String,density:Float):Bitmap{
    require(source.length in 1..65536 && density in 1f..4f&&!source.contains("<!DOCTYPE",true)&&!source.contains("<!ENTITY",true))
    val doc=Jsoup.parse(source,"",Parser.xmlParser())
    val root=doc.children().singleOrNull()?:error("Choose one XML drawable")
    fun num(value:String,default:Float):Float{
        if(value.isBlank())return default
        return requireNotNull(value.removeSuffix("dp").toFloatOrNull()).also{require(it.isFinite()&&it in 0f..2048f)}
    }
    val size=(100*density).toInt().coerceIn(100,400)
    val bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap);val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    try{
        when(root.tagName()){
            "shape"->{
                require(root.attr("android:shape") in setOf("","rectangle","oval")){"Supports rectangle/oval shapes"}
                require(root.children().all{it.tagName() in setOf("solid","stroke","corners","size")})
                val solid=root.children().firstOrNull{it.tagName()=="solid"}?:error("Add a literal solid color")
                paint.color=androidColor(solid.attr("android:color"))
                val pad=4*density;val bounds=RectF(pad,pad,size-pad,size-pad)
                val radius=root.children().firstOrNull{it.tagName()=="corners"}?.let{num(it.attr("android:radius"),0f)*density}?:0f
                val oval=root.attr("android:shape")=="oval"
                fun draw(){if(oval)canvas.drawOval(bounds,paint)else canvas.drawRoundRect(bounds,radius,radius,paint)}
                draw()
                root.children().firstOrNull{it.tagName()=="stroke"}?.let{
                    paint.style=Paint.Style.STROKE;paint.strokeWidth=num(it.attr("android:width"),1f)*density
                    paint.color=androidColor(it.attr("android:color"));draw()
                }
            }
            "vector"->{
                val width=num(root.attr("android:viewportWidth"),0f);val height=num(root.attr("android:viewportHeight"),0f)
                require(width>0&&height>0&&root.childrenSize() in 1..64&&root.children().all{it.tagName()=="path"}){"Supports literal vector paths, without group transforms/clip paths"}
                canvas.scale(size/width,size/height)
                root.children().forEach{element->
                    val data=element.attr("android:pathData");require(data.length in 1..4000)
                    val path=requireNotNull(PathParser.createPathFromPathData(data))
                    path.fillType=if(element.attr("android:fillType")=="evenOdd")android.graphics.Path.FillType.EVEN_ODD else android.graphics.Path.FillType.WINDING
                    val fill=element.attr("android:fillColor")
                    if(fill.isNotBlank()){paint.style=Paint.Style.FILL;paint.color=androidColor(fill);canvas.drawPath(path,paint)}
                    val stroke=element.attr("android:strokeColor")
                    if(stroke.isNotBlank()){paint.style=Paint.Style.STROKE;paint.color=androidColor(stroke);paint.strokeWidth=num(element.attr("android:strokeWidth"),1f);canvas.drawPath(path,paint)}
                    require(fill.isNotBlank()||stroke.isNotBlank()){"Vector paths need a literal fill or stroke color"}
                }
            }
            else->error("Drawable preview supports simple shape and vector XML only")
        }
        return bitmap
    }catch(e:Throwable){bitmap.recycle();throw e}
}
