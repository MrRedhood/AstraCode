package com.astracode.app

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.text.Html
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import com.astracode.connectors.AstraOfflineNetwork
import org.json.JSONArray
import org.json.JSONObject

internal data class LocalDocumentation(val id:String,val title:String,val source:String,val text:String,val savedAt:Long){
    init{require(id.matches(Regex("[a-f0-9]{32}"))&&title.length in 1..120&&source.length<=500&&text.length in 1..256000&&savedAt>0)}
}
private const val DOCUMENTATION_SLOT="local-docs-v1"
private val documentationHosts=setOf("developer.android.com","kotlinlang.org","docs.python.org","developer.mozilla.org","nodejs.org",
    "docs.gradle.org","docs.oracle.com","go.dev","doc.rust-lang.org","docs.flutter.dev","react.dev","vuejs.org","git-scm.com","www.sqlite.org")
internal fun documentationUrl(value:String):URI?{
    if(value!=cleaned(value)||value.length !in 1..500||value.any{it.isISOControl()||it=='\\'||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})return null
    val uri=runCatching{URI(value)}.getOrNull()?:return null
    return uri.takeIf{it.scheme=="https"&&it.host?.lowercase() in documentationHosts&&it.port in listOf(-1,443)&&it.rawUserInfo==null&&it.rawQuery==null&&it.rawFragment==null}
}
internal fun decodeDocumentation(raw:String):List<LocalDocumentation>{
    if(raw.isBlank())return emptyList()
    require(raw.length<=4_000_000)
    ContractJson(raw,4_000_000).parse()
    val array=JSONArray(raw);require(array.length()<=12)
    val docs=List(array.length()){i->
        val item=array.getJSONObject(i)
        LocalDocumentation(item.getString("id"),item.getString("title"),item.getString("source"),item.getString("text"),item.getLong("savedAt")).also{
            require(it.source=="Local import"||documentationUrl(it.source)!=null)
            require(it.text==cleaned(it.text)&&it.title==cleaned(it.title))
        }
    }
    require(docs.distinctBy{it.id}.size==docs.size)
    return docs
}
internal fun encodeDocumentation(docs:List<LocalDocumentation>):String{
    require(docs.size<=12)
    val array=JSONArray(docs.map{d->JSONObject().put("id",d.id).put("title",d.title).put("source",d.source).put("text",d.text).put("savedAt",d.savedAt)})
    return array.toString().also{require(it.length<=4_000_000);decodeDocumentation(it)}
}
internal fun readLocalDocumentation(records:ProjectRecords)=decodeDocumentation(records.read(DOCUMENTATION_SLOT)["docs"].orEmpty())
internal fun storeLocalDocumentation(records:ProjectRecords,docs:List<LocalDocumentation>){
    records.save(DOCUMENTATION_SLOT,if(docs.isEmpty())emptyMap()else mapOf("docs" to encodeDocumentation(docs)))
}
internal fun readBoundedDocumentation(input:InputStream,check:()->Unit={}):String{
    val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
    while(true){
        check()
        val count=input.read(buffer);if(count<0)break
        require(out.size()+count<=512*1024){"Document exceeds 512 KiB"}
        out.write(buffer,0,count)
    }
    val text=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
    require('\u0000' !in text&&text.isNotBlank()){"Choose UTF-8 documentation text"}
    return text
}
internal fun inertDocumentationText(input:String,html:Boolean):String{
    require(input.length<=512*1024)
    val text=if(html){
        val stripped=stripInertHiddenMarkup(input)
        // HTML is converted to inert text. No WebView, image loader, links or execution.
        Html.fromHtml(stripped,Html.FROM_HTML_MODE_LEGACY).toString()
    }else input
    return cleaned(text).filter{ch->ch=='\n'||ch=='\t'||(!ch.isISOControl()&&ch !in '\u202a'..'\u202e'&&ch !in '\u2066'..'\u2069')}.trim().take(256000).also{require(it.isNotBlank()){"Empty readable document"}}
}
internal fun newLocalDocumentation(title:String,source:String,content:String):LocalDocumentation{
    val safeTitle=cleaned(title.trim()).take(120)
    require(safeTitle.isNotBlank()&&safeTitle==title.trim().take(120))
    require(source=="Local import"||documentationUrl(source)!=null)
    val id=contentId((source+"\n"+safeTitle+"\n"+content).toByteArray()).take(32)
    return LocalDocumentation(id,safeTitle,source,content,System.currentTimeMillis())
}
internal fun downloadLocalDocumentation(url:String,check:()->Unit={}):String{
    val exact=requireNotNull(documentationUrl(url)){"Choose a supported official documentation HTTPS URL without query or credentials"}
    val conn=AstraOfflineNetwork.openHttp(exact.toURL()) as HttpsURLConnection
    try{
        conn.instanceFollowRedirects=false;conn.connectTimeout=10000;conn.readTimeout=10000;conn.requestMethod="GET"
        conn.setRequestProperty("Accept","text/plain, text/markdown, text/html")
        conn.setRequestProperty("Cookie","")
        conn.useCaches=false
        require(conn.responseCode==200){"Non-success response; redirects are not followed"}
        val kind=conn.contentType?.substringBefore(';')?.trim()?.lowercase()
        require(kind in setOf("text/plain","text/markdown","text/html","application/xhtml+xml")){"Unsupported documentation encoding/type"}
        require(conn.contentLengthLong in -1..512*1024L){"Document exceeds 512 KiB"}
        return conn.inputStream.use{inertDocumentationText(readBoundedDocumentation(it,check),kind in setOf("text/html","application/xhtml+xml"))}
    }finally{AstraOfflineNetwork.closeHttp(conn)}
}

internal data class LocalClip(val id:String,val label:String,val text:String,val snippet:Boolean,val at:Long)
private const val CLIPBOARD_SLOT="local-clipboard-v1"
internal data class LocalClipState(val enabled:Boolean,val items:List<LocalClip>)
internal fun localClipSensitive(raw:String):Boolean =
    raw!=cleaned(raw)||raw.length>16000||raw.any{(it.isISOControl()&&it!='\n'&&it!='\t')||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}||
    Regex("""(?i)(?:password|passwd|api[_ -]?key|access[_ -]?token|private[_ -]?key|client[_ -]?secret|authorization|cookie|session[_ -]?id)\s*[:=]\s*\S+""").containsMatchIn(raw)||
    raw.contains("-----BEGIN",true)
internal fun decodeLocalClips(text:String):LocalClipState{
    if(text.isBlank())return LocalClipState(false,emptyList())
    require(text.length<=1_000_000)
    ContractJson(text,1_000_000).parse()
    val root=JSONObject(text);val enabled=root.getBoolean("enabled");val a=root.getJSONArray("items")
    require(a.length()<=50)
    val clips=List(a.length()){i->
        val o=a.getJSONObject(i)
        val item=LocalClip(o.getString("id"),o.getString("label"),o.getString("text"),o.getBoolean("snippet"),o.getLong("at"))
        require(item.id.matches(Regex("[a-f0-9]{32}"))&&item.label.length in 1..80&&!localClipSensitive(item.label)&&item.text.isNotBlank()&&!localClipSensitive(item.text)&&item.at>0)
        item
    }
    require(enabled||clips.isEmpty())
    require(clips.distinctBy{it.id}.size==clips.size)
    return LocalClipState(enabled,clips)
}
internal fun encodeLocalClips(state:LocalClipState):String=
    JSONObject().put("enabled",state.enabled).put("items",JSONArray(state.items.map{item->
        JSONObject().put("id",item.id).put("label",item.label).put("text",item.text).put("snippet",item.snippet).put("at",item.at)
    })).toString().also{decodeLocalClips(it)}
internal fun loadLocalClips(records:ProjectRecords)=decodeLocalClips(records.read(CLIPBOARD_SLOT)["state"].orEmpty())
internal fun saveLocalClips(records:ProjectRecords,state:LocalClipState){
    records.save(CLIPBOARD_SLOT,if(!state.enabled)emptyMap()else mapOf("state" to encodeLocalClips(state)))
}
internal fun addLocalClip(state:LocalClipState,label:String,raw:String,snippet:Boolean):LocalClipState{
    require(state.enabled){"Enable local history first"}
    require(raw.isNotBlank()&&!localClipSensitive(raw)){"Sensitive or oversized clipboard text was not retained"}
    require(label.trim().length in 1..80&&!localClipSensitive(label))
    val id=contentId((snippet.toString()+"\n"+label.trim()+"\n"+raw).toByteArray()).take(32)
    val entry=LocalClip(id,label.trim(),raw,snippet,System.currentTimeMillis())
    val rest=state.items.filterNot{it.id==id}
    val snippets=(listOf(entry)+rest).filter{it.snippet}.take(25)
    val history=(listOf(entry)+rest).filterNot{it.snippet}.take(25)
    return LocalClipState(true,(snippets+history).sortedByDescending{it.at})
}
internal fun currentClipboardText(manager:ClipboardManager):String?{
    val clip=manager.primaryClip?:return null
    if(clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE",false)==true)return null
    if(clip.itemCount!=1)return null
    val text=clip.getItemAt(0).text?.toString()?:return null
    return text.takeIf{it.isNotBlank()&&!localClipSensitive(it)}
}
internal fun copyProtectedSnippet(manager:ClipboardManager,content:String){
    require(!localClipSensitive(content))
    val clip=ClipData.newPlainText("AstraCode snippet",content)
    clip.description.extras=PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
    manager.setPrimaryClip(clip)
}

/** Linear scan before inert HTML conversion; avoids repeated regex backtracking on malformed long script/style tags. */
private fun stripInertHiddenMarkup(input:String):String=buildString(input.length){
    var at=0
    while(at<input.length){
        val next=input.indexOf('<',at)
        if(next<0){append(input,at,input.length);break}
        append(input,at,next)
        val tag=listOf("script","style").firstOrNull{name->
            input.regionMatches(next+1,name,0,name.length,ignoreCase=true)&&
                input.getOrNull(next+1+name.length)?.let{it.isWhitespace()||it=='>'||it=='/'}==true
        }
        if(tag==null){append('<');at=next+1;continue}
        // Quoted > inside opening tag cannot be used to bypass suppression: search closing tag
        // directly from the opening position; over-removal is safe for inert documentation.
        val close=input.indexOf("</"+tag,next+1+tag.length,ignoreCase=true)
        if(close<0)break
        val end=input.indexOf('>',close+2+tag.length)
        if(end<0)break
        at=end+1
    }
}

