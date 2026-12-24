package com.astracode.app

import org.json.JSONArray
import org.json.JSONObject

/** Presentation-only editor settings; excludes paths, source, notes and macro contents. */
internal object PortableEditorAppearance{
    private val keys=setOf("version","ligatures","lineHeight","letterSpacing","cursor","cursorTint","whitespace","numbers",
        "syntax","palette","selection","symbols","semantic","rainbow","sticky","lenses","inlays","gestures")
    fun encode(value:LocalEditorAppearance):String{
        require(value.symbols.all{it==cleaned(it)}){"Remove sensitive-looking custom keyboard entries before exporting"}
        return JSONObject().put("version",1).put("ligatures",value.ligatures).put("lineHeight",value.lineHeight)
            .put("letterSpacing",value.letterSpacing).put("cursor",value.cursor).put("cursorTint",value.cursorTint)
            .put("whitespace",value.whitespace).put("numbers",value.numbers).put("syntax",value.syntax)
            .put("palette",value.palette).put("selection",value.selection).put("symbols",JSONArray(value.symbols))
            .put("semantic",value.semantic).put("rainbow",value.rainbow).put("sticky",value.sticky)
            .put("lenses",value.lenses).put("inlays",value.inlays).put("gestures",JSONArray(value.gestures)).toString()
    }
    fun decode(raw:String):LocalEditorAppearance{
        val obj=ContractJson(raw,8192).parse() as? Map<*,*>?:error("Invalid editor settings")
        require(obj.keys==keys)
        fun int(key:String)=(obj[key] as? java.math.BigDecimal?:error("Invalid integer")).intValueExact()
        fun str(key:String)=obj[key] as? String?:error("Invalid editor setting")
        fun yes(key:String)=obj[key] as? Boolean?:error("Invalid editor toggle")
        fun list(key:String)=(obj[key] as? List<*>)?.map{it as? String?:error("Invalid list item")}?:error("Invalid list")
        require(int("version")==1)
        val result=LocalEditorAppearance(str("ligatures"),int("lineHeight"),int("letterSpacing"),str("cursor"),str("cursorTint"),
            str("whitespace"),str("numbers"),yes("syntax"),str("palette"),str("selection"),list("symbols"),
            yes("semantic"),yes("rainbow"),yes("sticky"),yes("lenses"),yes("inlays"),list("gestures"))
        require(result.symbols.all{it==cleaned(it)}){"Sensitive-looking keyboard entries are not portable"}
        return result
    }
}
