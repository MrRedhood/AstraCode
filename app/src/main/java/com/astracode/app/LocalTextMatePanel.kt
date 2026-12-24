package com.astracode.app

import android.net.Uri
import java.io.InputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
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
    guardedDevelopmentArchiveRead(uri){
        withContext(Dispatchers.IO){
            open().use{input->
                val output=java.io.ByteArrayOutputStream()
                val buffer=ByteArray(4096)
                while(true){
                    currentCoroutineContext().ensureActive()
                    val count=input.read(buffer)
                    if(count<0)break
                    require(count>0&&output.size()+count<=LocalTextMateGrammars.BUNDLE_LIMIT){"Grammar bundle exceeds size limit or unreadable stream"}
                    output.write(buffer,0,count)
                }
                output.toByteArray().decodeToString(throwOnInvalidSequence=true)
            }
        }
    }

@Composable
internal fun Bench.localTextMatePanel(){
    val context=LocalContext.current.applicationContext
    var raw by remember{mutableStateOf("")}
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
    SectionHeading("TextMate grammar import (offline)")
    Note("Import a single TextMate JSON object or a JSON array of up to six grammar objects. Supports match, begin/end, named capture scopes, local #repository and imported scope.name / scope.name#repository includes. Each bundle member declares fileTypes (empty array = embedded only). No scripts, injections, capture retokenization or unsupported Oniguruma constructs. Local import works offline; third-party/cloud document providers require a managed online session. 32 KiB per grammar; conflicts and invalid dependency graphs are rejected before saving. Imported rules override the basic lexer for matching extensions.")
    Note("Large files use bounded viewport highlighting; multiline state preceding a large viewport may be unavailable. Ambiguous repeated regexes and excessive repetition counts are refused before installation; bounded native search limits fall back to basic highlighting. This is a bounded Java-regex subset, not full TextMate/Oniguruma compatibility.")
    if(com.astracode.connectors.AstraOfflineNetwork.enabled)Note("AstraOffline: only known built-in local Android document providers are readable.")
    button("Open JSON grammar or bundle",!loading){pick.launch("application/json")}
    button("Example TextMate JSON",!loading){
        largeImport=null;fileTypes=""
        raw="""{"scopeName":"source.astraexample","name":"Example TextMate","fileTypes":["astraexample"],"patterns":[{"include":"#comment"},{"name":"keyword.control.astra","match":"\\b(rule|entity)\\b"}],"repository":{"comment":{"patterns":[{"name":"comment.line.double-slash.astra","begin":"//","end":"$"}]}}}"""
        message="Example loaded; review before saving."
    }
    button("Example embedded grammar bundle",!loading){
        largeImport=null;fileTypes=""
        raw="""[{"scopeName":"text.astra-template","fileTypes":["atpl"],"patterns":[{"name":"meta.embedded","begin":"<code>","end":"</code>","patterns":[{"include":"source.astra-expression"}]}]},{"scopeName":"source.astra-expression","fileTypes":[],"patterns":[{"name":"keyword.control","match":"\\b(print|let)\\b"}]}]"""
        message="Example bundle loaded; review before saving."
    }
    if(largeImport!=null){
        Note("Large local file loaded (${largeImport?.length?:0} characters). Showing a read-only 4096-character preview; installation uses the complete file.")
        button("Clear file and paste smaller JSON",!loading){largeImport=null;raw="";fileTypes=""}
    }
    OutlinedTextField(raw,{raw=it.take(LocalTextMateGrammars.GRAMMAR_LIMIT)},label={Text("TextMate JSON")},minLines=4,maxLines=8,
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
                message="Installed grammar set. Reopen any existing editor to refresh colors."
            }catch(error:kotlinx.coroutines.CancellationException){throw error}
            catch(error:Exception){message=error.message?:"Invalid or unsupported grammar bundle"}
            finally{loading=false}
        }
    }
    button("Remove all imported TextMate grammars",!loading){
        message=runCatching{LocalTextMateGrammars.reset(context);installed=emptyList();"Imported grammars removed."}
            .getOrElse{it.message?:"Could not remove grammars"}
    }
    installed.forEach{Note(it)}
    if(message.isNotBlank())Note(message)
}
