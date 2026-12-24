package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.localTextMatePanel(){
    val context=LocalContext.current.applicationContext
    var raw by remember{mutableStateOf("")}
    var fileTypes by remember{mutableStateOf("")}
    var message by remember{mutableStateOf("")}
    var installed by remember{mutableStateOf(LocalTextMateGrammars.descriptions())}
    var loading by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri!=null){
            loading=true
            scope.launch{
                try{
                    val text=withContext(Dispatchers.IO){
                        requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                            val output=java.io.ByteArrayOutputStream()
                            val buffer=ByteArray(4096)
                            while(true){
                                val count=input.read(buffer);if(count<0)break
                                require(output.size()+count<=LocalTextMateGrammars.GRAMMAR_LIMIT){"Grammar file exceeds 32 KiB"}
                                output.write(buffer,0,count)
                            }
                            output.toByteArray().decodeToString(throwOnInvalidSequence=true)
                        }
                    }
                    raw=text;message="Loaded grammar for review; not installed."
                }catch(error:kotlinx.coroutines.CancellationException){throw error}
                catch(error:Exception){message=error.message?:"Cannot read grammar"}finally{loading=false}
            }
        }
    }
    SectionHeading("TextMate grammar import (offline)")
    Note("Import a TextMate JSON grammar file or paste JSON. Supports match, begin/end, named capture scopes, bounded nested/recursive local includes and Java regex. No scripts, external includes, capture retokenization or unsupported Oniguruma constructs. Six grammars maximum; exact suffix conflicts rejected. Imported TextMate rules override built-in/custom lexer colors for matching extensions.")
    Note("Large files use bounded viewport highlighting; multiline state preceding a large viewport may be unavailable. If a grammar exceeds the safety budget, the basic lexer is used instead.")
    button("Open JSON grammar file",!loading){pick.launch("application/json")}
    button("Example TextMate JSON",!loading){
        raw="""{"scopeName":"source.astraexample","name":"Example TextMate","fileTypes":["astraexample"],"patterns":[{"include":"#comment"},{"name":"keyword.control.astra","match":"\\b(rule|entity)\\b"}],"repository":{"comment":{"patterns":[{"name":"comment.line.double-slash.astra","begin":"//","end":"$"}]}}}"""
        message="Example loaded; review before saving."
    }
    OutlinedTextField(raw,{raw=it.take(32768)},label={Text("TextMate JSON")},minLines=4,maxLines=8,
        modifier=Modifier.fillMaxWidth(),enabled=idle&&!loading)
    OutlinedTextField(fileTypes,{fileTypes=it.take(300)},label={Text("File extensions if missing (comma separated)")},
        singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=idle&&!loading)
    button("Validate and install local grammar",!loading){
        message=runCatching{
            val selected=fileTypes.split(',').map{it.trim().removePrefix(".")}.filter{it.isNotEmpty()}
            LocalTextMateGrammars.save(context,raw,selected);installed=LocalTextMateGrammars.descriptions()
            "Saved grammar. Reopen any existing editor to refresh colors."
        }.getOrElse{it.message?:"Invalid or unsupported grammar"}
    }
    button("Remove all imported TextMate grammars",!loading){
        message=runCatching{LocalTextMateGrammars.reset(context);installed=emptyList();"Imported grammars removed."}
            .getOrElse{it.message?:"Could not remove grammars"}
    }
    installed.forEach{Note(it)}
    if(message.isNotBlank())Note(message)
}
