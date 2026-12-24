package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

@Composable
internal fun Bench.editorAppearancePanel(){
    val context=LocalContext.current.applicationContext
    var style by remember{mutableStateOf(EditorAppearancePrefs.load(context))}
    var symbols by remember{mutableStateOf(style.symbols.joinToString("\n"))}
    var lineHeight by remember{mutableStateOf(style.lineHeight.toString())}
    var letterSpacing by remember{mutableStateOf(style.letterSpacing.toString())}
    var result by remember{mutableStateOf("")}
    SectionHeading("Editor appearance and keyboard")
    Note("Private offline editor settings. Whitespace/indent marks never change source. Font ligatures depend on the installed font. Block cursor uses a stationary visual cell where a character exists; line cursor remains at end-of-line. Reopen editor after saving. Word wrap/font size remain in existing editor drawer.")
    Text("Ligatures");choices(listOf("System","On","Off"),style.ligatures){style=style.copy(ligatures=it)}
    OutlinedTextField(lineHeight,{lineHeight=it.take(2)},label={Text("Line height sp (0 = default, 12–45)")},modifier=Modifier.fillMaxWidth())
    OutlinedTextField(letterSpacing,{letterSpacing=it.take(2)},label={Text("Letter spacing tenths of sp (0–20)")},modifier=Modifier.fillMaxWidth())
    Text("Cursor");choices(listOf("Line","Block"),style.cursor){style=style.copy(cursor=it)}
    choices(listOf("Theme","Cyan","Amber"),style.cursorTint){style=style.copy(cursorTint=it)}
    Text("Whitespace");choices(listOf("Off","Indent guides","All whitespace"),style.whitespace){style=style.copy(whitespace=it)}
    Text("Line numbers");choices(listOf("Auto","On","Off"),style.numbers){style=style.copy(numbers=it)}
    Row { Checkbox(style.syntax,{style=style.copy(syntax=it)});Text("Syntax highlighting") }
    Row { Checkbox(style.semantic,{style=style.copy(semantic=it)});Text("Local declaration and scoped-reference colors") }
    Row { Checkbox(style.rainbow,{style=style.copy(rainbow=it)});Text("Rainbow bracket depth") }
    Row { Checkbox(style.sticky,{style=style.copy(sticky=it)});Text("Sticky enclosing scope header") }
    Row { Checkbox(style.lenses,{style=style.copy(lenses=it)});Text("Local code lens (candidate references)") }
    Row { Checkbox(style.inlays,{style=style.copy(inlays=it)});Text("Literal-expression type inlay hints") }
    Note("Advanced structure overlays support balanced Kotlin/Java/JS/TS files up to 64k UTF-16 units. Compiler semantic tokens, global type resolution and unsupported dialects are not inferred.")
    Text("Syntax colors");choices(listOf("Default","Soft","Bright"),style.palette){style=style.copy(palette=it)}
    Text("Selection tint");choices(listOf("Theme","Cyan","Amber"),style.selection){style=style.copy(selection=it)}
    Note("Cursor pad gestures. Map each direction to precise cursor motion, a single reviewed editor action or no action. Gestures apply only on the dedicated pad; ordinary touch selection and scrolling remain unchanged.")
    listOf("Swipe left","Swipe right","Swipe up","Swipe down").forEachIndexed{index,label->
        Text(label)
        choices(LocalEditorAppearance.GESTURE_ACTIONS,style.gestures[index]){action->
            style=style.copy(gestures=style.gestures.toMutableList().apply{this[index]=action})
        }
    }
    OutlinedTextField(symbols,{symbols=it.take(400)},label={Text("Keyboard symbols, one literal per line; Tab is special")},
        minLines=3,maxLines=6,modifier=Modifier.fillMaxWidth())
    button("Save local editor appearance"){
        result=runCatching{
            style=style.copy(lineHeight=lineHeight.toInt(),letterSpacing=letterSpacing.toInt(),symbols=symbols.split('\n'))
            EditorAppearancePrefs.save(context,style);"Saved appearance and keyboard symbols."
        }.getOrElse{it.message?:"Invalid appearance"}
    }
    button("Restore editor appearance defaults"){
        result=runCatching{
            val defaults=LocalEditorAppearance();EditorAppearancePrefs.save(context,defaults);style=defaults
            symbols=style.symbols.joinToString("\n");lineHeight="0";letterSpacing="0";"Restored defaults."
        }.getOrElse{it.message?:"Could not restore settings"}
    }
    if(result.isNotBlank())Note(result)
}

@Composable
internal fun WithEditorSelectionTint(appearance:LocalEditorAppearance, content: @Composable () -> Unit) {
    val current=androidx.compose.foundation.text.selection.LocalTextSelectionColors.current
    val color=appearance.tint(current.handleColor,appearance.selection)
    val chosen=if(appearance.selection=="Theme")current else
        androidx.compose.foundation.text.selection.TextSelectionColors(color,color.copy(alpha=.35f))
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.foundation.text.selection.LocalTextSelectionColors provides chosen,content=content)
}
