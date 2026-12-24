package com.astracode.app

import org.w3c.dom.Element
import java.io.StringWriter
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

internal data class ArchitectNode(val id:String,val name:String,val kind:String,val path:String,val line:Int)
internal data class ArchitectEdge(val from:String,val to:String,val evidence:String)
internal data class ArchitectDiagram(val nodes:List<ArchitectNode>,val edges:List<ArchitectEdge>)
internal data class ArchitectMetric(val path:String,val lines:Int,val decisions:Int,val todos:Int,val outgoing:Int,val incoming:Int)
internal data class ArchitectSnapshot(
    val classes:ArchitectDiagram,val modules:ArchitectDiagram,val calls:ArchitectDiagram,val data:ArchitectDiagram,
    val navigation:ArchitectDiagram,val cycles:List<List<String>>,val metrics:List<ArchitectMetric>
)

private val architectSourceTypes=setOf("kt","java","js","ts","tsx","jsx","py","cpp","c","h","cs","go","rs")

/** Mask comments and quoted strings while retaining offsets/newlines. Basic C-family and Python
 * comments/ordinary string literals; template/interpolated strings and macros are not compiled. */
internal fun architectMasked(text:String,python:Boolean=false):String{
    val out=text.toCharArray();var i=0
    fun blank(at:Int){if(out[at]!='\n'&&out[at]!='\r')out[at]=' '}
    while(i<text.length){
        val c=text[i]
        if(python&&c=='#'||!python&&text.startsWith("//",i)){
            while(i<text.length&&text[i]!='\n'){blank(i);i++}
        }else if(!python&&text.startsWith("/*",i)){
            val end=text.indexOf("*/",i+2).let{if(it<0)text.length else it+2}
            while(i<end){blank(i);i++}
        }else if(c=='"'||c=='\''||c=='\u0060'){
            val triple=c!='\u0060'&&text.startsWith(c.toString().repeat(3),i)
            val count=if(triple)3 else 1
            repeat(count){blank(i);i++}
            while(i<text.length){
                if(text[i]=='\\'){
                    blank(i);i++
                    if(i<text.length){blank(i);i++}
                }else if(text.startsWith(c.toString().repeat(count),i)){
                    repeat(count){blank(i);i++}
                    break
                }else {blank(i);i++}
            }
        }else i++
    }
    return String(out)
}

private fun architectLine(source:String,offset:Int)=source.take(offset).count{it=='\n'}+1
private fun architectEdges(nodes:List<ArchitectNode>,edges:List<ArchitectEdge>) =
    ArchitectDiagram(nodes.distinctBy{it.id}.take(240),edges.distinctBy{Triple(it.from,it.to,it.evidence)}.take(500))
private val architectClassPattern=Regex("""(?m)^[ \t]*(?:(?:public|private|protected|internal|open|abstract|data|sealed|final|export|static)\s+)*(class|interface|object|struct|enum(?:\s+class)?|record)\s+([A-Za-z_]\w*)[ \t]*([^\n{;]{0,200})""")
private val architectFunctionPattern=Regex("""(?m)^[ \t]*(?:(?:public|private|protected|internal|open|override|abstract|final|export|static|async|suspend|inline|operator)\s+)*(?:fun|function|def|void|int|String|boolean|double|float)\s+([A-Za-z_]\w*)\s*\(""")
private val architectCallPattern=Regex("""(?<![\w.])([A-Za-z_]\w*)\s*\(""")
private val architectAssignmentPattern=Regex("""(?m)^[ \t]*(?:val|var|let|const)\s+([A-Za-z_]\w*)\s*=\s*([A-Za-z_]\w*)\s*(?:[;,\r\n]|$)""")
private val architectModuleDep=Regex("""\b(?:api|implementation|compileOnly|runtimeOnly|testImplementation|androidTestImplementation)\s*\(?\s*project\s*\(\s*(?:path\s*[=:]\s*)?["'](:[a-zA-Z0-9_-]+(?::[a-zA-Z0-9_-]+)*)["']\s*\)""")
private val architectTodo=Regex("""\b(?:TODO|FIXME|HACK)\b""")
private val architectDecision=Regex("""\b(?:if|else|when|switch|case|for|while|catch)\b|&&|\|\|""")


private val localFlowLanguages=setOf("kt","java","js","jsx","ts","tsx")
private val localFlowName=Regex("[A-Za-z_][A-Za-z0-9_]*")
private val localFlowDecl=Regex("""(?:val|var|let|const)\s+([A-Za-z_]\w*)(?:\s*:\s*[A-Za-z_][\w.]*\??)?\s*=\s*(.+)""")
private val localFlowJavaDecl=Regex("""(?:final\s+)?[A-Za-z_][\w.]*(?:\[\])?\s+([A-Za-z_]\w*)\s*=\s*(.+)""")
private val localFlowAssign=Regex("""([A-Za-z_]\w*)\s*=\s*(.+)""")
private val localFlowCall=Regex("""([A-Za-z_]\w*)\s*\(([^()]*)\)""")
private val localFlowControl=setOf("if","when","for","while","switch","catch","return","throw","break","continue","try","do","else")
private data class LocalFlowFunction(val node:ArchitectNode,val params:List<String>,val bodyStart:Int,val bodyEnd:Int,val flat:Boolean)
private fun localFlowMatching(body:String,start:Int,open:Char,close:Char,limit:Int):Int?{
    require(body.getOrNull(start)==open)
    var depth=0
    for(i in start until minOf(body.length,start+limit)){
        if(body[i]==open){depth++;if(depth>32)return null}
        if(body[i]==close){depth--;if(depth==0)return i}
    }
    return null
}
private fun localFlowParameters(source:String,language:String):List<String>?{
    if(source.isBlank())return emptyList()
    if(source.length>1024)return null
    val tokens=source.split(',').map(String::trim)
    if(tokens.size>12)return null
    val typed=Regex("""([A-Za-z_]\w*)\s*:\s*[A-Za-z_][\w.]*\??""")
    val java=Regex("""(?:final\s+)?[A-Za-z_][\w.]*(?:\[\])?\s+([A-Za-z_]\w*)""")
    val names=tokens.map{token->
        when(language){
            "kt"->typed.matchEntire(token)?.groupValues?.get(1)
            "java"->java.matchEntire(token)?.groupValues?.get(1)
            else->if(localFlowName.matches(token))token else typed.matchEntire(token)?.groupValues?.get(1)
        }?:return null
    }
    return names.takeIf{it.distinct().size==it.size}
}

/**
 * Bounded straight-line lexical def/use candidates. Only recognized simple flat brace functions;
 * parameter nodes and local assignment versions are unique per function/statement. Unsupported
 * control flow, compound values, declarations or assignment expressions stop that region rather
 * than inventing a merge. Calls bind arguments only to an unambiguous supported declaration
 * of the same arity. No return value propagation, alias resolution, compiler binding or taint proof.
 */
internal fun architectLocalDataFlow(masked:Map<String,String>,functions:List<ArchitectNode>,cancel:()->Unit={}):ArchitectDiagram {
    val nodes=linkedMapOf<String,ArchitectNode>()
    val edges=mutableListOf<ArchitectEdge>()
    fun add(id:String,name:String,kind:String,path:String,line:Int):ArchitectNode? {
        if(id in nodes)return nodes.getValue(id)
        if(nodes.size>=240)return null
        return ArchitectNode(id,name,kind,path,line).also{nodes[id]=it}
    }
    fun link(from:ArchitectNode?,to:ArchitectNode?,label:String){
        if(from!=null&&to!=null&&edges.size<500)edges+=ArchitectEdge(from.id,to.id,label)
    }
    val declarations=functions.associateBy{it.id}
    val covered=mutableMapOf<String,MutableList<IntRange>>()
    val scopes=mutableListOf<LocalFlowFunction>()
    masked.forEach outer@{(path,text)->
        cancel()
        val language=path.substringAfterLast('.')
        if(language !in localFlowLanguages)return@outer
        architectFunctionPattern.findAll(text).take(100).forEach eachHit@{ hit->
            val leftParen=hit.range.last
            val rightParen=localFlowMatching(text,leftParen,'(',')',1200)?:return@eachHit
            val firstBrace=text.indexOf('{',rightParen+1)
            if(firstBrace<0||firstBrace-rightParen>120)return@eachHit
            val header=text.substring(rightParen+1,firstBrace).trim()
            if(header.isNotEmpty()&&!Regex(""":\s*[A-Za-z_][\w.]*\??""").matches(header))return@eachHit
            val end=localFlowMatching(text,firstBrace,'{','}',24000)
            if(end==null){
                covered.getOrPut(path){mutableListOf()}+=firstBrace until minOf(text.length,firstBrace+24000)
                return@eachHit
            }
            covered.getOrPut(path){mutableListOf()}+=firstBrace..end
            val line=architectLine(text,hit.range.first)
            val id="$path:$line:"+hit.groupValues[1]
            val node=declarations[id]?:return@eachHit
            val args=localFlowParameters(text.substring(leftParen+1,rightParen),language)?:return@eachHit
            val body=text.substring(firstBrace+1,end)
            if(scopes.size<120)scopes+=LocalFlowFunction(node,args,firstBrace+1,end,'{' !in body&&'}' !in body)
        }
    }
    val unique=functions.groupBy{it.name}.filterValues{it.size==1}.mapValues{it.value.single().id}
    val flat=scopes.filter{it.flat}
    val byId=flat.associateBy{it.node.id}
    val params=flat.associate{scope->
        scope.node.id to scope.params.associateWith{name->
            if(nodes.size<100)add(scope.node.id+":param:"+name,name,"parameter definition",scope.node.path,scope.node.line) else null
        }
    }
    flat.forEach{scope->
        cancel()
        val local=params.getValue(scope.node.id).filterValues{it!=null}.mapValues{requireNotNull(it.value)}.toMutableMap()
        val text=masked.getValue(scope.node.path)
        val body=text.substring(scope.bodyStart,scope.bodyEnd)
        var statement=0
        var cursor=scope.bodyStart
        val maxStatements=120
        // String/comment literals were masked. Only simple line/semicolon-separated statements
        // have a binding; unknown/branched statements end the region.
        for(part in body.split(Regex("[;\n]"))){
            cancel()
            val line=architectLine(text,cursor+part.indexOfFirst{!it.isWhitespace()}.coerceAtLeast(0))
            cursor+=part.length+1
            val raw=part.trim()
            if(raw.isEmpty())continue
            if(++statement>maxStatements||nodes.size>=240)break
            if(raw.length>512||raw.substringBefore(' ').substringBefore('(') in localFlowControl)break
            val scopeId=scope.node.id
            fun node(name:String,kind:String,role:String)=add("$scopeId:$line:$statement:$role:$name",name,kind,scope.node.path,line)
            fun read(name:String)=local[name]?:node(name,"unresolved local input name","read")
            fun call(call:MatchResult):Boolean{
                val called=call.groupValues[1]
                if(called in localFlowControl)return false
                val values=call.groupValues[2].trim().let{if(it.isEmpty())emptyList()else it.split(',').map(String::trim)}
                if(values.size>12||values.any{!localFlowName.matches(it)||it in setOf("true","false","null")||it in localFlowControl})return false
                val target=unique[called]?.let(byId::get)?.takeIf{it.params.size==values.size}
                values.forEachIndexed{index,value->
                    val argument=node(value,"argument ${index+1} to $called","arg$index")
                    link(read(value),argument,"Direct identifier argument candidate")
                    if(target!=null)link(argument,params[target.node.id]?.get(target.params[index]),"Unique same-arity call → parameter candidate")
                }
                return true
            }
            val declaration=localFlowDecl.matchEntire(raw)?:if(scope.node.path.endsWith(".java"))localFlowJavaDecl.matchEntire(raw)else null
            val assignment=if(declaration==null)localFlowAssign.matchEntire(raw) else null
            if(declaration!=null||assignment!=null){
                val row=declaration?:requireNotNull(assignment)
                val target=row.groupValues[1]
                val value=row.groupValues[2].trim()
                if(declaration!=null&&target in local||assignment!=null&&target !in local)break
                val destination=node(target,if(declaration!=null)"local definition" else "assignment version","write")?:break
                if(localFlowName.matches(value)&&value !in setOf("true","false","null")){
                    link(read(value),destination,"Straight-line definition → identifier read / assignment")
                }else if(value.matches(Regex("""(?:true|false|null|-?[0-9]{1,12}(?:\.[0-9]{1,12})?)"""))){
                    link(node("literal","literal initializer","literal"),destination,"Literal → local definition")
                }else{
                    val invocation=localFlowCall.matchEntire(value)?:break
                    if(!call(invocation))break
                    link(node(invocation.groupValues[1],"unresolved call result","return"),destination,"Assignment from call result; no return propagation")
                }
                local[target]=destination
            }else{
                val invocation=localFlowCall.matchEntire(raw)?:break
                if(!call(invocation))break
            }
        }
    }
    // Preserve independent direct-assignment evidence outside covered function bodies,
    // but never join these nodes by name across lines/scopes.
    masked.forEach{(path,text)->
        cancel()
        architectAssignmentPattern.findAll(text).take(50).forEach{match->
            if(covered[path].orEmpty().none{match.range.first in it}&&nodes.size<=238){
                val line=architectLine(text,match.range.first)
                val a=match.groupValues[1];val b=match.groupValues[2]
                if(a!=b){
                    val dest=add("$path:$line:to:$a",a,"isolated written name",path,line)
                    val src=add("$path:$line:from:$b",b,"isolated read name",path,line)
                    link(src,dest,"Standalone lexical assignment candidate; no scoped binding")
                }
            }
        }
    }
    return architectEdges(nodes.values.toList(),edges)
}

internal fun architectCycles(diagram:ArchitectDiagram):List<List<String>>{
    val edges=diagram.edges.groupBy{it.from}.mapValues{(_,v)->v.map{it.to}.distinct()}
    val open=linkedSetOf<String>();val closed=mutableSetOf<String>();val cycles=mutableListOf<List<String>>()
    fun visit(id:String){
        if(cycles.size>=30||id in closed)return
        if(id in open){
            val ring=open.dropWhile{it!=id}+id
            if(ring !in cycles)cycles+=ring
            return
        }
        open+=id
        edges[id].orEmpty().forEach{visit(it)}
        open-=id;closed+=id
    }
    diagram.nodes.forEach{visit(it.id)}
    return cycles
}

internal fun architectSnapshot(sources:Map<String,String>,cancel:()->Unit={}):ArchitectSnapshot{
    require(sources.size<=2000&&sources.values.sumOf{it.length.toLong()}<=4L*1024*1024)
    val masked=linkedMapOf<String,String>()
    sources.forEach{(path,body)->
        cancel()
        if(path.substringAfterLast('.') in architectSourceTypes)masked[path]=architectMasked(body,path.endsWith(".py"))
    }
    val classNodes=mutableListOf<ArchitectNode>()
    val inheritance=mutableMapOf<String,String>()
    val functions=mutableListOf<ArchitectNode>()
    val ranges=mutableMapOf<String,Pair<Int,Int>>()
    masked.forEach{(path,text)->
        cancel()
        architectClassPattern.findAll(text).take(80).forEach{hit->
            if(classNodes.size<240){
                val line=architectLine(text,hit.range.first)
                val node=ArchitectNode("$path:$line:"+hit.groupValues[2],hit.groupValues[2],hit.groupValues[1],path,line)
                classNodes+=node;inheritance[node.id]=hit.groupValues[3]
            }
        }
        val hits=architectFunctionPattern.findAll(text).take(100).toList()
        hits.forEachIndexed{i,hit->
            if(functions.size<240) {
                val line=architectLine(text,hit.range.first)
                val node=ArchitectNode("$path:$line:"+hit.groupValues[1],hit.groupValues[1],"function candidate",path,line)
                functions+=node;ranges[node.id]=hit.range.last+1 to (hits.getOrNull(i+1)?.range?.first?:text.length)
            }
        }

    }
    val uniqueClass=classNodes.groupBy{it.name}.filterValues{it.size==1}.mapValues{it.value.single()}
    val classEdges=classNodes.flatMap{node->
        // Restrict to a simple, explicit superclass/interface after :, extends or implements.
        val suffix=inheritance[node.id].orEmpty()
        val clause=Regex("""(?:\bextends\b|\bimplements\b|:)\s*([A-Za-z_]\w*)""").find(suffix)
        val target=clause?.groupValues?.get(1)?.let(uniqueClass::get)
        if(target!=null&&target.id!=node.id)listOf(ArchitectEdge(node.id,target.id,"Explicit inheritance candidate"))else emptyList()
    }
    val uniqueFunctions=functions.groupBy{it.name}.filterValues{it.size==1}.mapValues{it.value.single()}
    val callEdges=functions.flatMap{node->
        cancel()
        val (from,to)=ranges.getValue(node.id)
        architectCallPattern.findAll(masked.getValue(node.path).substring(from,to))
            .mapNotNull{uniqueFunctions[it.groupValues[1]]}.distinctBy{it.id}.take(30)
            .map{ArchitectEdge(node.id,it.id,"Unqualified call in declaration region (candidate)")}.toList()
    }.take(500)
    val moduleNodes=sources.keys.filter{it.substringAfterLast('/') in setOf("build.gradle","build.gradle.kts")}
        .map{path->val folder=path.substringBeforeLast('/',"");val id=if(folder.isEmpty())":" else ":"+folder.replace('/',':')
            ArchitectNode(id,id,"Gradle directory",path,1)}.distinctBy{it.id}.take(240)
    val available=moduleNodes.map{it.id}.toSet()
    val moduleEdges=moduleNodes.flatMap{node->
        cancel()
        val original=sources.getValue(node.path)
        val prefix=architectMasked(original)
        architectModuleDep.findAll(original).take(60)
            .filter{it.groupValues[1] in available}
            .filter{hit-> // Ignore fully commented lines and block comment regions.
                prefix.getOrNull(hit.range.first)?.isWhitespace()==false
            }
            .map{ArchitectEdge(node.id,it.groupValues[1],"Literal Gradle project dependency · line "+architectLine(sources.getValue(node.path),it.range.first))}.toList()
    }.take(500)
    val moduleDiagram=architectEdges(moduleNodes,moduleEdges)
    val navigationNodes=mutableListOf<ArchitectNode>();val navigationEdges=mutableListOf<ArchitectEdge>()
    sources.filterKeys{Regex("""(?:^|/)res/navigation(?:-[^/]+)?/[^/]+\.xml$""").containsMatchIn(it)}.entries.take(50)
        .forEach{(path,source)->
            cancel()
            if(source.length<=65536)runCatching{architectNavigation(path,source)}.getOrNull()?.let{
                if(navigationNodes.size+it.nodes.size<=240){
                    navigationNodes+=it.nodes;navigationEdges+=it.edges.take(500-navigationEdges.size)
                }
            }
        }
    val metrics=masked.map{(path,text)->
        cancel()
        val lineCount=sources.getValue(path).lineSequence().count()
        val outgoing=callEdges.count{edge-> edge.from.startsWith("$path:") && !edge.to.startsWith("$path:")}
        val incoming=callEdges.count{edge-> edge.to.startsWith("$path:") && !edge.from.startsWith("$path:")}
        ArchitectMetric(path,lineCount,architectDecision.findAll(text).count(),architectTodo.findAll(sources.getValue(path)).count(),outgoing,incoming)
    }.sortedByDescending{it.decisions+it.todos*3+it.incoming+it.outgoing}.take(240)
    return ArchitectSnapshot(
        architectEdges(classNodes,classEdges),moduleDiagram,architectEdges(functions,callEdges),architectLocalDataFlow(masked,functions,cancel),
        architectEdges(navigationNodes,navigationEdges),architectCycles(moduleDiagram),metrics
    )
}

private val navId=Regex("""@\+?id/([a-z][a-z0-9_]{0,63})""")
private fun navAttr(e:Element,key:String)=e.getAttribute(key)
private fun navName(value:String)=navId.matchEntire(value)?.groupValues?.get(1)

internal fun architectNavigation(path:String,source:String):ArchitectDiagram{
    require(source.length in 1..65536)
    val root=xmlRoot(source)
    require(root.tagName=="navigation"&&root.getAttribute("xmlns:android")=="http://schemas.android.com/apk/res/android"&&
        root.getAttribute("xmlns:app")=="http://schemas.android.com/apk/res-auto")
    val all=root.getElementsByTagName("*")
    require(all.length<=120)
    val elements=(0 until all.length).map{all.item(it) as Element}
        .filter{it.tagName in setOf("fragment","activity","dialog","navigation")}
        .mapNotNull{e->navName(navAttr(e,"android:id"))?.let{it to e}}
    require(elements.map{it.first}.distinct().size==elements.size)
    val names=elements.map{it.first}.toSet()
    val nodes=elements.map{(id,e)->ArchitectNode("$path#$id",id,e.tagName,path,1)}
    val edges=elements.flatMap{(id,e)->
        (0 until e.childNodes.length).mapNotNull{e.childNodes.item(it) as? Element}
            .filter{it.tagName=="action"}.mapNotNull{action->
                navName(navAttr(action,"app:destination"))?.takeIf{it in names}?.let{ArchitectEdge("$path#$id","$path#$it","Navigation XML action: "+navAttr(action,"android:id"))}
            }
    }
    return architectEdges(nodes,edges)
}

internal fun architectAddNavigationAction(path:String,source:String,from:String,to:String,action:String):String{
    val diagram=architectNavigation(path,source)
    require(from!=to&&action.matches(Regex("[a-z][a-z0-9_]{0,63}")))
    require(listOf(from,to).all{n->diagram.nodes.any{it.name==n}})
    val root=xmlRoot(source)
    val all=root.getElementsByTagName("*")
    val elements=(0 until all.length).map{all.item(it) as Element}
    require(elements.none{navName(it.getAttribute("android:id"))==action}){"Action ID already exists"}
    val owner=elements.single{it.tagName in setOf("fragment","dialog","activity","navigation")&&navName(it.getAttribute("android:id"))==from}
    require(owner.tagName!="navigation"){"Choose a concrete destination"}
    val element=root.ownerDocument.createElement("action").apply{
        setAttribute("android:id","@+id/$action");setAttribute("app:destination","@id/$to")
    }
    owner.appendChild(element)
    val output=StringWriter()
    val trans=TransformerFactory.newInstance().newTransformer()
    trans.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION,"yes")
    trans.transform(DOMSource(root.ownerDocument),StreamResult(output))
    val result=output.toString()
    require(architectNavigation(path,result).edges.any{it.from=="$path#$from"&&it.to=="$path#$to"&&it.evidence.endsWith("@+id/$action")})
    return result
}

internal fun architectBoundaryViolations(snapshot:ArchitectSnapshot,rules:String):List<String>{
    require(rules.length<=3000)
    val pairs=rules.lineSequence().filter{it.isNotBlank()}.map{line->
        val parts=line.split("->").map(String::trim)
        require(parts.size==2&&parts.all{it.isNotBlank()&&it.length<=120}){"One forbidden path pair per line: domain/ -> ui/"}
        parts[0] to parts[1]
    }.take(25).toList()
    val diagrams=listOf(snapshot.classes,snapshot.modules,snapshot.calls)
    return diagrams.flatMap{graph->
        val nodes=graph.nodes.associateBy{it.id}
        graph.edges.mapNotNull{edge->
            val from=nodes[edge.from]?.path?:return@mapNotNull null
            val to=nodes[edge.to]?.path?:return@mapNotNull null
            if(pairs.any{(a,b)->a in from&&b in to})"$from → $to · "+edge.evidence else null
        }
    }.distinct().take(160)
}
