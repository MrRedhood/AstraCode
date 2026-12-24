package com.astracode.app

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

internal data class LocalEditorAppearance(
    val ligatures:String="System",
    val lineHeight:Int=0,
    val letterSpacing:Int=0, // tenths of sp
    val cursor:String="Line",
    val cursorTint:String="Theme",
    val whitespace:String="Off",
    val numbers:String="Auto",
    val syntax:Boolean=true,
    val palette:String="Default",
    val selection:String="Theme",
    val symbols:List<String> = DEFAULT_SYMBOLS,
    val semantic:Boolean=false,val rainbow:Boolean=false,val sticky:Boolean=false,val lenses:Boolean=false,val inlays:Boolean=false,
    val gestures:List<String> = List(4){"Cursor"},
) {
    init{
        require(ligatures in setOf("System","On","Off") && lineHeight in 0..45 &&
            (lineHeight==0||lineHeight>=12) && letterSpacing in 0..20)
        require(cursor in setOf("Line","Block")&&cursorTint in setOf("Theme","Cyan","Amber"))
        require(whitespace in setOf("Off","Indent guides","All whitespace"))
        require(numbers in setOf("Auto","On","Off")&&palette in setOf("Default","Soft","Bright")&&selection in setOf("Theme","Cyan","Amber"))
        require(gestures.size==4&&gestures.all{it in GESTURE_ACTIONS}){"Invalid gesture action"}
        require(symbols.size in 1..24 && symbols.distinct().size==symbols.size &&
            symbols.all{it.isNotBlank()&&it.length<=12&&it.none{c->c.isISOControl()||c in '\u202a'..'\u202e'||c in '\u2066'..'\u2069'}})
    }
    fun style(base:TextStyle):TextStyle = base.copy(
        fontFeatureSettings=when(ligatures){"On"->"\"liga\" 1, \"calt\" 1";"Off"->"\"liga\" 0, \"calt\" 0";else->base.fontFeatureSettings},
        lineHeight=if(lineHeight==0)base.lineHeight else lineHeight.sp,
        letterSpacing=if(letterSpacing==0)base.letterSpacing else (letterSpacing/10f).sp,
    )
    fun gestureFor(dx:Float,dy:Float):String{
        val index=if(kotlin.math.abs(dx)>=kotlin.math.abs(dy)){if(dx<0)0 else 1}else{if(dy<0)2 else 3}
        return gestures[index]
    }
    fun showNumbers(wide:Boolean)=when(numbers){"On"->true;"Off"->false;else->wide}
    fun tint(fallback:Color,choice:String=cursorTint)=when(choice){"Cyan"->Color(0xFF55D8DC);"Amber"->Color(0xFFFFC45D);else->fallback}
    fun syntaxStyle(style:SpanStyle):SpanStyle{
        if(palette=="Default" || style.color==Color.Unspecified)return style
        val color=style.color
        val mix=if(palette=="Soft")0.18f else 0.40f
        val target=if(palette=="Soft")0.65f else 1f
        return style.copy(color=Color(color.red*(1-mix)+target*mix,color.green*(1-mix)+target*mix,
            color.blue*(1-mix)+target*mix,color.alpha))
    }
    fun glyphs(source:String,absoluteStart:Int=0,whole:String=source):String{
        if(whitespace=="Off")return source
        val out=StringBuilder(source.length)
        // Compute leading column only from the immediately preceding line.
        var lineStart=if(absoluteStart<=0)0 else whole.lastIndexOf('\n',absoluteStart-1)+1
        var leading=(lineStart until absoluteStart).all{whole[it]==' '||whole[it]=='\t'}
        var column=absoluteStart-lineStart
        source.forEach { c->
            val shown=when {
                c=='\n' -> c
                whitespace=="All whitespace"&&c==' ' -> '·'
                whitespace=="All whitespace"&&c=='\t' -> '→'
                whitespace=="Indent guides"&&leading&&c==' '&&column%4==0 -> '│'
                whitespace=="Indent guides"&&leading&&c=='\t' -> '│'
                else->c
            }
            out.append(shown)
            if(c=='\n'){column=0;leading=true}
            else{column++;if(c!=' '&&c!='\t')leading=false}
        }
        return out.toString()
    }
    companion object{
        val GESTURE_ACTIONS=listOf("Cursor","Undo","Redo","Indent","Find","Definition","References","Source tools","None")
        val DEFAULT_SYMBOLS=listOf("Tab","{","}","(",")","[","]",";","=","/","|","\\","\"",":","<",">")
    }
}
internal object EditorAppearancePrefs{
    private const val NAME="astracode_editor_appearance_v1"
    fun load(context:Context):LocalEditorAppearance{
        val p=context.getSharedPreferences(NAME,Context.MODE_PRIVATE)
        return runCatching{LocalEditorAppearance(
            p.getString("ligatures","System")!!,p.getInt("lineHeight",0),p.getInt("letterSpacing",0),
            p.getString("cursor","Line")!!,p.getString("cursorTint","Theme")!!,p.getString("whitespace","Off")!!,
            p.getString("numbers","Auto")!!,p.getBoolean("syntax",true),p.getString("palette","Default")!!,
            p.getString("selection","Theme")!!,
            p.getString("symbols",null)?.split('\n')?:LocalEditorAppearance.DEFAULT_SYMBOLS,
            p.getBoolean("semantic",false),p.getBoolean("rainbow",false),p.getBoolean("sticky",false),p.getBoolean("lenses",false),p.getBoolean("inlays",false),
            p.getString("gestures",null)?.split('|')?:List(4){"Cursor"}
        )}.getOrElse{LocalEditorAppearance()}
    }
    fun save(context:Context,value:LocalEditorAppearance){
        check(context.getSharedPreferences(NAME,Context.MODE_PRIVATE).edit()
            .putString("ligatures",value.ligatures).putInt("lineHeight",value.lineHeight).putInt("letterSpacing",value.letterSpacing)
            .putString("cursor",value.cursor).putString("cursorTint",value.cursorTint).putString("whitespace",value.whitespace)
            .putString("numbers",value.numbers).putBoolean("syntax",value.syntax).putString("palette",value.palette)
            .putString("selection",value.selection).putString("symbols",value.symbols.joinToString("\n"))
            .putBoolean("semantic",value.semantic).putBoolean("rainbow",value.rainbow).putBoolean("sticky",value.sticky)
            .putBoolean("lenses",value.lenses).putBoolean("inlays",value.inlays).putString("gestures",value.gestures.joinToString("|")).commit()){"Could not save editor appearance"}
    }
}
