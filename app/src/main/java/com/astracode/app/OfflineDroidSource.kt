package com.astracode.app

import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

private const val DROID_ANDROID_NS="http://schemas.android.com/apk/res/android"
internal data class DroidSourceField(val kind:String,val name:String,val value:String)
private fun droidXml(source:String,root:String):Document {
    require(source.length in 1..65536 && source==cleaned(source) && '\u0000' !in source
        && !source.contains("<!DOCTYPE",true) && !source.contains("<!ENTITY",true) && !source.contains("http://www.w3.org/2001/XInclude",true)){"Unsafe or oversized XML"}
    val parser=DocumentBuilderFactory.newInstance().apply{
        isNamespaceAware=true;isValidating=false;isExpandEntityReferences=false;try{isXIncludeAware=false}catch(_:UnsupportedOperationException){/* XInclude namespace rejected above. */}
    }.newDocumentBuilder()
    parser.setEntityResolver{_,_->throw SAXException("External entities are not supported")}
    val document=parser.parse(InputSource(StringReader(source)))
    require(document.documentElement.tagName==root){"Choose a "+root+" source XML document"}
    return document
}
private fun children(element:Element):List<Element> =
    (0 until element.childNodes.length).mapNotNull{element.childNodes.item(it) as? Element}
private fun exactChild(element:Element,tag:String,name:String,android:Boolean=false):Element?{
    val matches=children(element).filter{it.tagName==tag &&
        (if(android)it.getAttributeNS(DROID_ANDROID_NS,"name") else it.getAttribute("name"))==name}
    require(matches.size<=1){"Duplicate target; edit manually"}
    return matches.singleOrNull()
}
private fun droidSerialize(document:Document):String{
    val out=StringWriter()
    TransformerFactory.newInstance().newTransformer().apply{
        setOutputProperty(OutputKeys.OMIT_XML_DECLARATION,"yes")
        setOutputProperty(OutputKeys.INDENT,"no")
    }.transform(DOMSource(document),StreamResult(out))
    return out.toString().also{require(it.length<=65536&&it==cleaned(it)){"Unsafe serialized source"}}
}
private fun simpleValue(kind:String,value:String){
    require(value.length<=2000&&value.none{it=='\u0000'||(it.isISOControl()&&it!='\n'&&it!='\t')})
    if(value.startsWith("@")||value.startsWith("?")){
        require(value.matches(Regex("""[@?](?:[A-Za-z0-9_.]+:)?[A-Za-z0-9_.]+/[A-Za-z0-9_.]+"""))){"Enter a plain Android resource reference"}
        return
    }
    when(kind){
        "color"->require(value.matches(Regex("#(?:[0-9A-Fa-f]{3}|[0-9A-Fa-f]{4}|[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})"))){"Enter an Android hex color"}
        "dimen"->require(value.matches(Regex("""-?(?:\d+(?:\.\d+)?|\.\d+)(?:dp|dip|sp|px|pt|in|mm)"""))){"Enter a dimension such as 12dp"}
        "string","style-item"->Unit
        else->error("Unsupported resource type")
    }
}
internal fun droidResourceFields(source:String):List<DroidSourceField>{
    val root=droidXml(source,"resources").documentElement
    return children(root).flatMap{e->
        val name=e.getAttribute("name")
        when(e.tagName){
            "string","color","dimen"->if(children(e).isEmpty()&&name.isNotBlank())listOf(DroidSourceField(e.tagName,name,e.textContent.orEmpty()))else emptyList()
            "style"->children(e).filter{it.tagName=="item"&&children(it).isEmpty()}.map{DroidSourceField("style-item",name+"/"+it.getAttribute("name"),it.textContent.orEmpty())}
            else->emptyList()
        }
    }.take(500)
}
internal fun droidEditResource(source:String,kind:String,name:String,value:String):String{
    simpleValue(kind,value)
    val doc=droidXml(source,"resources");val root=doc.documentElement
    val element:Element
    if(kind=="style-item"){
        val parts=name.split('/')
        require(parts.size==2&&parts[0].matches(Regex("[A-Za-z][A-Za-z0-9_.]{0,100}"))&&
            parts[1].matches(Regex("(?:android:)?[A-Za-z][A-Za-z0-9_.]{0,100}"))){"Use StyleName/itemName"}
        val style=exactChild(root,"style",parts[0])?:doc.createElement("style").also{it.setAttribute("name",parts[0]);root.appendChild(it)}
        element=exactChild(style,"item",parts[1])?:doc.createElement("item").also{it.setAttribute("name",parts[1]);style.appendChild(it)}
    }else{
        require(name.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,100}"))){"Use a plain Android resource name"}
        element=exactChild(root,kind,name)?:doc.createElement(kind).also{it.setAttribute("name",name);root.appendChild(it)}
    }
    require(children(element).isEmpty()){"Formatted/nested resource cannot be replaced by the simple editor"}
    element.textContent=value
    return droidSerialize(doc)
}
private val componentTags=setOf("activity","service","receiver","provider","activity-alias")
private fun componentName(value:String):Boolean=value.matches(Regex("""(?:\.[A-Za-z_$][A-Za-z0-9_$]*|[A-Za-z_$][A-Za-z0-9_$]*)(?:\.[A-Za-z_$][A-Za-z0-9_$]*){0,30}"""))&&value.length<=220
private fun permissionName(value:String):Boolean=value.matches(Regex("""[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*){1,30}"""))&&value.length<=220
internal fun droidManifestFields(source:String):List<DroidSourceField>{
    val root=droidXml(source,"manifest").documentElement
    val apps=children(root).filter{it.tagName=="application"}
    require(apps.size<=1){"Multiple application nodes"}
    return buildList{
        children(root).filter{it.tagName=="uses-permission"}.forEach{
            add(DroidSourceField("permission",it.getAttributeNS(DROID_ANDROID_NS,"name"),"declared"))
        }
        apps.singleOrNull()?.let{app->
            children(app).filter{it.tagName in componentTags}.forEach{
                add(DroidSourceField(it.tagName,it.getAttributeNS(DROID_ANDROID_NS,"name"),
                    "exported="+it.getAttributeNS(DROID_ANDROID_NS,"exported").ifBlank{"not explicitly set"}+
                    " · enabled="+it.getAttributeNS(DROID_ANDROID_NS,"enabled").ifBlank{"not explicitly set"}))
            }
        }
    }.take(500)
}
/** Source manifest only, never modifies installed or compiled package. */
internal fun droidEditManifest(source:String,kind:String,name:String,operation:String,value:String):String{
    val doc=droidXml(source,"manifest");val root=doc.documentElement
    require(root.lookupNamespaceURI("android")==DROID_ANDROID_NS){"Manifest must declare the standard Android namespace"}
    if(kind=="permission"){
        require(permissionName(name)&&operation in setOf("add","remove"))
        val old=exactChild(root,"uses-permission",name,true)
        if(operation=="add"&&old==null){
            root.appendChild(doc.createElement("uses-permission").also{it.setAttributeNS(DROID_ANDROID_NS,"android:name",name)})
        }else if(operation=="remove"&&old!=null){
            root.removeChild(old)
        }
    }else{
        require(kind in componentTags&&componentName(name))
        val app=children(root).filter{it.tagName=="application"}.singleOrNull()?:error("Choose manifest with one application")
        val old=exactChild(app,kind,name,true)
        if(operation=="add"){
            require(old==null&&kind!="activity-alias"){"Component already exists or requires manual alias target"}
            val component=doc.createElement(kind)
            component.setAttributeNS(DROID_ANDROID_NS,"android:name",name)
            component.setAttributeNS(DROID_ANDROID_NS,"android:exported","false")
            if(kind=="provider"){
                require(permissionName(value)){"Enter one explicit provider authority"}
                require(children(app).none{it.getAttributeNS(DROID_ANDROID_NS,"authorities").split(';').contains(value)}){"Authority already declared"}
                component.setAttributeNS(DROID_ANDROID_NS,"android:authorities",value)
            }
            app.appendChild(component)
        }else{
            require(operation in setOf("exported","enabled","label"))
            requireNotNull(old){"Existing component not found"}
            if(operation=="label")simpleValue("string",value) else require(value=="true"||value=="false"){"Use true or false"}
            old.setAttributeNS(DROID_ANDROID_NS,"android:"+operation,value)
        }
    }
    return droidSerialize(doc)
}
/** Basic Smali source structure only. Assembly/runtime verification is separate. */
internal fun droidCheckSmali(source:String):List<String>{
    require(source.length in 1..65536&&source==cleaned(source)&&'\u0000' !in source){"Unsafe or oversized text"}
    val issues=mutableListOf<String>()
    var methods=0;var classes=0
    source.lineSequence().forEachIndexed{index,raw->
        val line=raw.trim()
        when{
            line.startsWith(".class ")->classes++
            line.startsWith(".method ")->{
                if(methods>0)issues+="Line "+(index+1)+": nested .method"
                methods++
            }
            line==".end method"||line.startsWith(".end method #")->{
                if(methods==0)issues+="Line "+(index+1)+": unmatched .end method" else methods--
            }
        }
    }
    if(classes!=1)issues+="Expected exactly one .class declaration"
    if(methods!=0)issues+="Unclosed .method block"
    return issues.take(30)
}
