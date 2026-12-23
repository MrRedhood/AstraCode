package com.astracode.app

import java.util.Base64

internal object OfflineDocumentPreview{
    private const val LIMIT=262144
    fun supports(path:String)=path.substringAfterLast('.').lowercase() in setOf("md","markdown","svg","html","htm","json")
    fun escape(text:String):String=buildString{
        text.forEach{ch->append(when(ch){'&'->"&amp;";'<'->"&lt;";'>'->"&gt;";'"'->"&quot;";'\''->"&#39;";else->ch.toString()})}
    }
    private const val PREFIX="""<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none';img-src data:;style-src 'unsafe-inline';script-src 'none';connect-src 'none';frame-src 'none';object-src 'none';form-action 'none'"><style>body{font-family:sans-serif;padding:12px;overflow-wrap:anywhere} pre,code{font-family:monospace;white-space:pre-wrap;background:#eeeeee} blockquote{border-left:3px solid #777;padding-left:12px} img{max-width:100%;height:auto} table{border-collapse:collapse}</style></head><body>"""
    private fun wrapper(body:String)=PREFIX+body+"</body></html>"
    fun markdown(source:String):String{
        require(source.toByteArray().size<=LIMIT)
        val output=StringBuilder()
        var fenced=false;var list=false
        fun endList(){if(list){output.append("</ul>");list=false}}
        source.lineSequence().forEach{line->
            if(line.trimStart().startsWith("```")||line.trimStart().startsWith("~~~")){
                endList()
                output.append(if(fenced)"</code></pre>" else "<pre><code>")
                fenced=!fenced
            }else if(fenced)output.append(escape(line)).append('\n')
            else{
                val heading=Regex("^(#{1,6})[ \t]+(.+)$").matchEntire(line)
                when{
                    heading!=null->{endList();val n=heading.groupValues[1].length;output.append("<h$n>").append(escape(heading.groupValues[2])).append("</h$n>")}
                    line.startsWith("- ")||line.startsWith("* ")->{
                        if(!list){output.append("<ul>");list=true}
                        output.append("<li>").append(escape(line.drop(2))).append("</li>")
                    }
                    line.startsWith("> ")->{endList();output.append("<blockquote>").append(escape(line.drop(2))).append("</blockquote>")}
                    line.isBlank()->{endList();output.append("<br>")}
                    else->{endList();output.append("<p>").append(escape(line)).append("</p>")}
                }
            }
        }
        endList();if(fenced)output.append("</code></pre>")
        return wrapper(output.toString())
    }
    fun svg(source:String):String{
        require(source.toByteArray().size<=LIMIT)
        val root=xmlRoot(source)
        require(root.tagName=="svg"){"Expected a standalone SVG root"}
        val permitted=setOf("svg","g","defs","path","rect","circle","ellipse","line","polyline","polygon","text","tspan","title","desc","linearGradient","radialGradient","stop","clipPath","mask","pattern","symbol","use")
        var count=0
        fun checkNode(element:org.w3c.dom.Element,depth:Int){
            require(depth<=32&&++count<=5000){"SVG exceeds structural limit"}
            require(element.tagName.substringAfter(':') in permitted){"Unsupported active or embedded SVG element"}
            val attrs=element.attributes
            require(attrs.length<=80)
            for(i in 0 until attrs.length){
                val attr=attrs.item(i);val name=attr.nodeName.substringAfter(':').lowercase();val value=attr.nodeValue.orEmpty()
                require(!name.startsWith("on")){"SVG event handlers are disabled"}
                if(name=="href")require(value.startsWith("#")&&value.length<=200){"Only internal fragment references are allowed"}
                if(value.contains("url(",true))require(Regex("(?i)url\\(\\s*#[A-Za-z0-9_.-]+\\s*\\)").containsMatchIn(value)&&
                    !Regex("(?i)url\\(\\s*(?!#)").containsMatchIn(value)){"External SVG URL is disabled"}
            }
            val children=element.childNodes
            for(i in 0 until children.length){
                val child=children.item(i)
                if(child is org.w3c.dom.Element)checkNode(child,depth+1)
            }
        }
        checkNode(root,0)
        val data=Base64.getEncoder().encodeToString(source.toByteArray())
        return wrapper("<img alt=\"Local SVG preview\" src=\"data:image/svg+xml;base64,$data\">")
    }
    fun html(source:String):String{
        require(source.toByteArray().size<=LIMIT)
        // Render author HTML with scripts/network disabled externally and first CSP.
        return wrapper(source)
    }
    data class JsonRow(val depth:Int,val label:String,val kind:String,val value:String)
    fun json(source:String):List<JsonRow>{
        require(source.toByteArray().size<=LIMIT)
        val root=ContractJson(source,LIMIT).parse()
        val rows=mutableListOf<JsonRow>()
        fun add(depth:Int,label:String,value:Any?){
            if(rows.size>=300)return
            when(value){
                is Map<*,*>->{rows+=JsonRow(depth,label,"object","${value.size} entries");for((key,child) in value){add(depth+1,key.toString().take(120),child);if(rows.size>=300)break}}
                is List<*>->{rows+=JsonRow(depth,label,"array","${value.size} items");for((index,child) in value.withIndex()){add(depth+1,"[$index]",child);if(rows.size>=300)break}}
                is String->rows+=JsonRow(depth,label,"string",value.take(240))
                is Boolean->rows+=JsonRow(depth,label,"boolean",value.toString())
                null->rows+=JsonRow(depth,label,"null","null")
                else->rows+=JsonRow(depth,label,"number",value.toString().take(240))
            }
        }
        add(0,"$",root)
        return rows
    }
}
