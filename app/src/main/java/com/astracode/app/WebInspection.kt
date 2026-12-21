package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// No JavaScript bridge. A local preview sends only a bounded description to its console.
// Treat this like any other page-supplied text. Never dispatch it as a command.
internal const val PICK_MARKER = "ASTRA_ELEMENT:"
internal val pickElement = """
(function(){
 if (window.__astraPick) return;
 window.__astraPick = true;
 document.addEventListener('click',function(e){
   window.__astraPick = false;
   e.preventDefault(); e.stopImmediatePropagation();
   const n=e.target, s=getComputedStyle(n), r=n.getBoundingClientRect();
   console.info('ASTRA_ELEMENT:'+JSON.stringify({
     tag:n.tagName, id:n.id.slice(0,100), classes:String(n.className).slice(0,160),
     width:Math.round(r.width), height:Math.round(r.height), color:s.color,
     background:s.backgroundColor, font:s.font, padding:s.padding,
     margin:s.margin, display:s.display, position:s.position, radius:s.borderRadius
   }).slice(0,1200));
 },{capture:true,once:true});
})();
""".trimIndent()

@Composable
internal fun WebLog(lines: List<String>, clear: () -> Unit) {
    SelectionContainer {
        Text(lines.takeLast(60).asReversed().joinToString("\n").ifEmpty { "Reload to capture requests and console messages." },
            Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(8.dp),
            style = MaterialTheme.typography.bodySmall)
    }
    TextButton(clear) { Text("Clear log") }
}
