package com.astracode.app

import android.net.Uri
import java.io.InputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A selected document may be backed by a third-party online provider. Hold the
 * shared external lease for the actual read, not just the picker launch. */
internal suspend fun readPickedTextMateGrammar(uri:Uri,open:()->InputStream):String=
    readPickedTextMateGrammarBounded(uri,LocalTextMateGrammars.BUNDLE_LIMIT,open)

private suspend fun readPickedTextMateGrammarBounded(uri:Uri,maxBytes:Int,open:()->InputStream):String=
    guardedDevelopmentArchiveRead(uri){
        withContext(Dispatchers.IO){
            open().use{input->
                val output=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(4096)
                while(true){
                    currentCoroutineContext().ensureActive()
                    val count=input.read(buffer)
                    if(count<0)break
                    require(count>0&&output.size()+count<=maxBytes){"Grammar bundle exceeds size limit or unreadable stream"}
                    output.write(buffer,0,count)
                }
                output.toByteArray().decodeToString(throwOnInvalidSequence=true)
            }
        }
    }

/** Read only into a temporary selection. A denied or malformed document
 * aborts the entire selection; no partial draft or grammar store update. */
internal suspend fun readPickedTextMateDocuments(uris:List<Uri>,open:(Uri)->InputStream):List<TextMateDocumentMember>{
    require(uris.size in 1..MAX_TEXTMATE_DOCUMENTS&&uris.distinct().size==uris.size){"Select one to six distinct grammar files"}
    return withContext(Dispatchers.IO){
        val members=mutableListOf<TextMateDocumentMember>()
        for(uri in uris){
            currentCoroutineContext().ensureActive()
            members+=parseTextMateDocument(readPickedTextMateGrammarBounded(uri,LocalTextMateGrammars.GRAMMAR_LIMIT){open(uri)})
        }
        checkedTextMateDocuments(members)
    }
}

// A prepared selection can also be passed in by a caller that already read
// its local documents; the Android picker populates the same draft state.
@Composable
internal fun Bench.localTextMatePanel(initialDocuments:List<TextMateDocumentMember> = emptyList()){
    val context=LocalContext.current.applicationContext
    var raw by remember{mutableStateOf("")}
    var documents by remember{mutableStateOf(initialDocuments)}
    var associations by remember{mutableStateOf<Map<String,String>>(emptyMap())}
    var embedded by remember{mutableStateOf<Set<String>>(emptySet())}
    var assembledDescriptions by remember{mutableStateOf<List<String>>(emptyList())}
    fun clearSelection(){documents=emptyList();associations=emptyMap();embedded=emptySet()}
    var largeImport by remember{mutableStateOf<String?>(null)}
    var fileTypes by remember{mutableStateOf("")}
    var message by remember{mutableStateOf("")}
    var installed by remember{mutableStateOf(LocalTextMateGrammars.descriptions())}
    var loading by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri!=null&&!loading){
            loading=true
            scope.launch{
                try{
                    val text=readPickedTextMateGrammar(uri){requireNotNull(context.contentResolver.openInputStream(uri))}
                    clearSelection();assembledDescriptions=emptyList()
                    largeImport=text.takeIf{it.length>LocalTextMateGrammars.GRAMMAR_LIMIT}
                    raw=if(largeImport==null)text else text.take(4096)
                    fileTypes=""
                    message="Loaded grammar for review; not installed."
                }catch(error:kotlinx.coroutines.CancellationException){throw error}
                catch(error:Exception){
                    message=if(error is com.astracode.connectors.AstraOfflineException)
                        "AstraOffline blocks this document provider; select a known local Android document."
                    else "Cannot read the selected UTF-8 grammar within the bundle limit."
                }finally{loading=false}
            }
        }
    }
    val pickMany=rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()){uris->
        if(uris.isNotEmpty()&&!loading){
            loading=true
            scope.launch{
                try{
                    val picked=readPickedTextMateDocuments(uris){uri->requireNotNull(context.contentResolver.openInputStream(uri))}
                    documents=picked;associations=emptyMap();embedded=emptySet()
                    message="Selected ${picked.size} grammar documents. Review file associations before assembling; nothing installed."
                }catch(error:kotlinx.coroutines.CancellationException){throw error}
                catch(error:Exception){
                    message=if(error is com.astracode.connectors.AstraOfflineException)
                        "AstraOffline blocks at least one selected document provider. Select only known local Android documents."
                    else "Selection not loaded: use one to six distinct valid UTF-8 grammar objects, at most 32 KiB each. Previous draft preserved."
                }finally{loading=false}
            }
        }
    }
    SectionHeading("TextMate grammar import (offline)")
    Note("Import a single TextMate JSON object or a JSON array of up to six grammar objects. Supports match, begin/end, named capture scopes, local #repository and imported scope.name / scope.name#repository includes. Each bundle member declares fileTypes (empty array = embedded only). No scripts, injections, capture retokenization or unsupported Oniguruma constructs. Local import works offline; third-party/cloud document providers require a managed online session. 32 KiB per grammar; conflicts and invalid dependency graphs are rejected before saving. Imported rules override the basic lexer for matching extensions.")
    Note("Large files use bounded viewport highlighting; multiline state preceding a large viewport may be unavailable. Ambiguous repeated regexes and excessive repetition counts are refused before installation; bounded native search limits fall back to basic highlighting. This is a bounded Java-regex subset, not full TextMate/Oniguruma compatibility.")
    if(com.astracode.connectors.AstraOfflineNetwork.enabled)Note("AstraOffline: only known built-in local Android document providers are readable.")
    button("Open JSON grammar or bundle",!loading){pick.launch("application/json")}
    button("Select multiple grammar files",!loading){pickMany.launch("application/json")}
    Note("Select up to six separate grammar JSON files. If a member omits fileTypes, choose its local file extensions or explicitly mark it embedded-only. The assembled bundle remains a draft until you validate and install.")
    button("Example TextMate JSON",!loading){
        clearSelection();assembledDescriptions=emptyList();largeImport=null;fileTypes=""
        raw="""{"scopeName":"source.astraexample","name":"Example TextMate","fileTypes":["astraexample"],"patterns":[{"include":"#comment"},{"name":"keyword.control.astra","match":"\\b(rule|entity)\\b"}],"repository":{"comment":{"patterns":[{"name":"comment.line.double-slash.astra","begin":"//","end":"$"}]}}}"""
        message="Example loaded; review before saving."
    }
    button("Example embedded grammar bundle",!loading){
        clearSelection();assembledDescriptions=emptyList();largeImport=null;fileTypes=""
        raw="""[{"scopeName":"text.astra-template","fileTypes":["atpl"],"patterns":[{"name":"meta.embedded","begin":"<code>","end":"</code>","patterns":[{"include":"source.astra-expression"}]}]},{"scopeName":"source.astra-expression","fileTypes":[],"patterns":[{"name":"keyword.control","match":"\\b(print|let)\\b"}]}]"""
        message="Example bundle loaded; review before saving."
    }
    if(documents.isNotEmpty()){
        SectionHeading("Review selected grammar files")
        documents.forEachIndexed{index,document->
            val scopeName=document.scope
            Note(scopeName)
            val declared=document.declaredExtensions
            if(declared!=null)Note(declared.joinToString().ifBlank{"Embedded grammar only"})
            else{
                OutlinedTextField(associations[scopeName].orEmpty(),{associations=associations+(scopeName to it.take(300))},
                    label={Text("File extensions for "+scopeName)},singleLine=true,
                    enabled=idle&&!loading&&scopeName !in embedded,
                    modifier=Modifier.fillMaxWidth().testTag("textmate-document-extensions-$index"))
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(scopeName in embedded,{selected->embedded=if(selected)embedded+scopeName else embedded-scopeName},
                        enabled=idle&&!loading,modifier=Modifier.testTag("textmate-document-embedded-$index"))
                    Text("Embedded grammar only")
                }
            }
        }
        val ready=documents.all{it.declaredExtensions!=null||it.scope in embedded||associations[it.scope].orEmpty().isNotBlank()}
        button("Assemble selected grammar bundle",!loading&&ready){
            val captured=documents
            val chosen=associations
            val embeddedOnly=embedded
            loading=true
            scope.launch{
                try{
                    val draft=withContext(Dispatchers.Default){
                        val mapped=captured.filter{it.declaredExtensions==null}.associate{member->
                            member.scope to if(member.scope in embeddedOnly)emptyList()
                                else textMateDocumentSuffixes(chosen[member.scope].orEmpty())
                        }
                        assembleTextMateDocuments(captured,mapped)
                    }
                    largeImport=draft.json.takeIf{it.length>LocalTextMateGrammars.GRAMMAR_LIMIT}
                    raw=if(largeImport==null)draft.json else draft.json.take(4096)
                    fileTypes=""
                    assembledDescriptions=draft.descriptions
                    clearSelection()
                    message="Assembled ${draft.descriptions.size} grammar documents for review. Not installed."
                }catch(error:kotlinx.coroutines.CancellationException){throw error}
                catch(error:Exception){message=error.message?:"Cannot assemble these grammar files"}
                finally{loading=false}
            }
        }
        button("Discard selected grammar files",!loading){clearSelection();message="Selection discarded. Previous draft preserved."}
    }else{
        if(assembledDescriptions.isNotEmpty()){
            SectionHeading("Assembled grammar bundle")
            assembledDescriptions.forEach{Note(it)}
        }
        if(largeImport!=null){
            Note("Large local file loaded (${largeImport?.length?:0} characters). Showing a read-only 4096-character preview; installation uses the complete file.")
            button("Clear file and paste smaller JSON",!loading){assembledDescriptions=emptyList();largeImport=null;raw="";fileTypes=""}
        }
        OutlinedTextField(raw,{assembledDescriptions=emptyList();raw=it.take(LocalTextMateGrammars.GRAMMAR_LIMIT)},label={Text("TextMate JSON")},minLines=4,maxLines=8,
            modifier=Modifier.fillMaxWidth(),enabled=idle&&!loading,readOnly=largeImport!=null)
        OutlinedTextField(fileTypes,{fileTypes=it.take(300)},label={Text("File extensions for single grammar if missing")},singleLine=true,
            modifier=Modifier.fillMaxWidth(),enabled=idle&&!loading&&!(largeImport?:raw).trimStart().startsWith("["))
        button("Validate and install local grammar",!loading){
            val source=largeImport?:raw
            val selected=if(source.trimStart().startsWith("["))emptyList() else
                fileTypes.split(',').map{it.trim().removePrefix(".")}.filter{it.isNotEmpty()}
            loading=true
            scope.launch{
                try{
                    withContext(Dispatchers.IO){LocalTextMateGrammars.save(context,source,selected)}
                    installed=LocalTextMateGrammars.descriptions()
                    assembledDescriptions=emptyList()
                    message="Installed grammar set. Reopen any existing editor to refresh colors."
                }catch(error:kotlinx.coroutines.CancellationException){throw error}
                catch(error:Exception){message=error.message?:"Invalid or unsupported grammar bundle"}
                finally{loading=false}
            }
        }
    }
    button("Remove all imported TextMate grammars",!loading&&documents.isEmpty()){
        message=runCatching{LocalTextMateGrammars.reset(context);installed=emptyList();"Imported grammars removed."}
            .getOrElse{it.message?:"Could not remove grammars"}
    }
    installed.forEach{Note(it)}
    if(message.isNotBlank())Note(message)
}
