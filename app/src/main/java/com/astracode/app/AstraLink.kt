package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.app.storage.WorkspaceSearchOptions
import com.astracode.connectors.AiConversationStore
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URI

/** Typed navigation, never a tool call or command execution. External text can only produce validated candidates. */
internal sealed interface AstraLink {
    data class File(val path:String):AstraLink
    data class Source(val path:String,val line:Int,val column:Int?=null):AstraLink
    data class Chat(val id:String):AstraLink
    data class CommandDraft(val command:String):AstraLink
    data class Setting(val category:String):AstraLink
    data class Documentation(val id:String):AstraLink
    data class GitDiff(val path:String,val staged:Boolean):AstraLink
    data class AgentTimeline(val workspaceHash:String):AstraLink
    data class LocalUrl(val url:String):AstraLink
    data class Test(val path:String,val line:Int=1):AstraLink
    data object BuildOutput:AstraLink
    data object Terminal:AstraLink
    data object Development:AstraLink
    data object WorkspaceManager:AstraLink
}
private val astraSearchCommands=listOf("pwd","ls -la","git status","git diff","./gradlew --offline tasks","./gradlew --offline test","npm test","npm run build","node --test","python -m pytest")
private fun astraSafePath(path:String):Boolean=path.length in 1..240&&path.none(Char::isISOControl)&&
    runCatching{WorkspaceSafety.validatePath(path)==path&&!WorkspaceSafety.isReservedPath(path)&&!isSigningMaterial(path)}.getOrDefault(false)
internal fun astraValidLink(link:AstraLink):Boolean=when(link){
    is AstraLink.File->astraSafePath(link.path)
    is AstraLink.Source->astraSafePath(link.path)&&isAiWorkspaceTextFile(link.path)&&link.line>0&&(link.column==null||link.column>0)
    is AstraLink.Test->astraSafePath(link.path)&&isAiWorkspaceTextFile(link.path)&&link.line>0
    is AstraLink.Chat->link.id.matches(Regex("[A-Za-z0-9_-]{1,160}"))
    is AstraLink.CommandDraft->link.command in astraSearchCommands
    is AstraLink.Setting->searchExperienceSettings("").any{it.category==link.category}
    is AstraLink.Documentation->link.id.matches(Regex("[a-f0-9]{32}"))
    is AstraLink.GitDiff->astraSafePath(link.path)
    is AstraLink.AgentTimeline->link.workspaceHash.matches(Regex("[a-f0-9]{12}"))
    is AstraLink.LocalUrl->astraLocalEndpoint(link.url)!=null
    AstraLink.BuildOutput,AstraLink.Terminal,AstraLink.Development,AstraLink.WorkspaceManager->true
}
internal fun astraLocalEndpoint(raw:String):URI?{
    if(raw.length !in 1..2000||raw!=cleaned(raw)||raw.any{it.isISOControl()||it=='\\'||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})return null
    val normalized=if(raw.startsWith("http://localhost:"))"http://127.0.0.1:"+raw.substringAfter("http://localhost:")else raw
    val uri=runCatching{URI(normalized)}.getOrNull()?:return null
    return uri.takeIf{it.scheme=="http"&&it.host=="127.0.0.1"&&it.port in 1024..65535&&it.rawUserInfo==null}
}
internal fun sameAstraLocalEndpoint(origin:URI,other:String):Boolean=
    astraLocalEndpoint(other)?.let{it.host==origin.host&&it.port==origin.port&&it.scheme==origin.scheme}==true
internal fun astraTerminalLocalLinks(text:String):List<AstraLink.LocalUrl> =
    Regex("""http://(?:127\.0\.0\.1|localhost):\d{1,5}[^\s<>"']{0,1500}""").findAll(text.take(20000))
        .mapNotNull{astraLocalEndpoint(it.value.trimEnd(')',']',',','.',';'))?.toASCIIString()?.let{url->AstraLink.LocalUrl(url)}}
        .distinct().take(10).toList()
internal data class UniversalSearchHit(val category:String,val title:String,val detail:String,val link:AstraLink)
internal data class UniversalSearchResult(val hits:List<UniversalSearchHit>,val note:String)
internal suspend fun localUniversalSearch(storage:WorkspaceStorage,workspace:String,chats:AiConversationStore,records:ProjectRecords,raw:String):UniversalSearchResult{
    val query=raw.trim()
    require(query.length in 2..120&&query==cleaned(query)&&query.none(Char::isISOControl)){"Enter a non-sensitive search term"}
    fun matches(value:String)=value.contains(query,true)
    val hits=mutableListOf<UniversalSearchHit>();val notes=mutableListOf<String>()
    astraSearchCommands.filter(::matches).forEach{hits+=UniversalSearchHit("Commands",it,"Populate terminal draft only",AstraLink.CommandDraft(it))}
    searchExperienceSettings(query).take(60).forEach{entry->hits+=UniversalSearchHit("Settings",entry.title,entry.category+" · "+entry.keywords,AstraLink.Setting(entry.category))}
    try{
        WorkspaceSafety.search(storage,WorkspaceSearchOptions(query=query,maxResults=60)).filter{astraSafePath(it.path)}.forEach{
            hits+=UniversalSearchHit("Files",it.path,it.sizeBytes.toString()+" bytes",AstraLink.File(it.path))
        }
    }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){notes+="File search bounded/unavailable"}
    try{
        val files=chatSnapshot(storage)
        if(files==null)notes+="Code search unavailable at project entry bound"
        else{
            var scanned=0;var remaining=4L*1024*1024;var count=0
            for((path,entry)in files){
                currentCoroutineContext().ensureActive()
                if(scanned>=600||remaining<=0||count>=60)break
                if(!astraSafePath(path)||!isAiWorkspaceTextFile(path)||entry.sizeBytes !in 1..minOf(remaining,98304L))continue
                val source=runCatching{projectText(storage,path)}.getOrNull()?:continue
                scanned++;remaining-=entry.sizeBytes
                source.lineSequence().forEachIndexed{i,line->
                    if(count<60&&matches(line)){
                        hits+=UniversalSearchHit("Code",path+":"+(i+1),cleaned(line).take(180),AstraLink.Source(path,i+1));count++
                    }
                }
            }
            notes+="Code: "+scanned+" bounded saved files scanned"
        }
    }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){notes+="Code search incomplete"}
    try{
        chats.listThreads(workspace,query,limit=30).forEach{thread->
            currentCoroutineContext().ensureActive()
            if(thread.workspaceId!=workspace)return@forEach
            val message=chats.loadMessages(thread.id,limit=80).lastOrNull{matches(it.content)}
            val snippet=message?.content?.let{text->
                val start=text.indexOf(query,ignoreCase=true).coerceAtLeast(0)
                cleaned(text.substring(maxOf(0,start-40),minOf(text.length,start+140))).take(180)
            }.orEmpty()
            hits+=UniversalSearchHit("Chats",cleaned(thread.title).take(120),snippet.ifBlank{"Matching saved conversation"},AstraLink.Chat(thread.id))
        }
    }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){notes+="Chat search unavailable"}
    try{
        readLocalDocumentation(records).filter{matches(it.title)||matches(it.text)}.forEach{doc->
            val start=doc.text.indexOf(query,ignoreCase=true).coerceAtLeast(0)
            val detail=doc.text.substring(maxOf(0,start-30),minOf(doc.text.length,start+140))
            hits+=UniversalSearchHit("Documentation",doc.title,detail,AstraLink.Documentation(doc.id))
        }
    }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){notes+="Documentation search unavailable"}
    return UniversalSearchResult(hits.filter{astraValidLink(it.link)},notes.joinToString(" · "))
}
internal data class GlobalLocalActivity(val label:String,val state:String,val target:AstraLink)
