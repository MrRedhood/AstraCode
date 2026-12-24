package com.astracode.app

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.io.File

@Suppress("DEPRECATION")
internal fun droidPackageComponents(context:Context,file:File):List<String>{
    val info=context.packageManager.getPackageArchiveInfo(file.absolutePath,
        PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS)
        ?:return listOf("Compiled component inspection is available for valid APKs; AAB component decoding is not supported here.")
    return buildList{
        add("Package "+info.packageName)
        fun row(kind:String,name:String,exported:Boolean)=kind+" · "+name+" · "+if(exported)"exported" else "not exported"
        info.activities.orEmpty().take(1200).forEach{add(row("Activity",it.name,it.exported))}
        info.services.orEmpty().take(1200).forEach{add(row("Service",it.name,it.exported))}
        info.receivers.orEmpty().take(1200).forEach{add(row("Receiver",it.name,it.exported))}
        info.providers.orEmpty().take(1200).forEach{add(row("Provider",it.name,it.exported)+" · "+it.authority.orEmpty().take(240))}
        if(size>=1200)add("Component display is bounded.")
    }
}
@Composable
internal fun OfflineDroidArtifactPanel(){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var result by remember{mutableStateOf<DroidArtifact?>(null)}
    var prior by remember{mutableStateOf<DroidArtifact?>(null)}
    var components by remember{mutableStateOf(emptyList<String>())}
    var work by remember{mutableStateOf<Job?>(null)}
    var message by remember{mutableStateOf("")}
    var view by remember{mutableStateOf("DEX")}
    var query by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf<String?>(null)}
    val chooser=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&work==null)work=scope.launch{
            try{
                val pair=withContext(Dispatchers.IO){
                    val local=File.createTempFile("droid-inspect-", ".apk",context.cacheDir)
                    try{
                        requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                            local.outputStream().use{output->
                                val block=ByteArray(65536);var total=0L
                                while(true){
                                    currentCoroutineContext().ensureActive()
                                    val n=input.read(block);if(n<0)break
                                    total+=n;require(total<=256L*1024*1024){"Package exceeds 256 MiB"}
                                    output.write(block,0,n)
                                }
                            }
                        }
                        val ctx=currentCoroutineContext()
                        droidArtifact(local){ctx.ensureActive()} to droidPackageComponents(context,local)
                    }finally{local.delete()}
                }
                prior=result;result=pair.first;components=pair.second
                selected=null;message="Read-only offline inspection finished."
            }catch(e:CancellationException){throw e}
            catch(e:Exception){message=cleaned(e.message.orEmpty()).take(180)}
            finally{work=null}
        }
    }
    SectionHeading("AstraDroid · Offline artifact explorer")
    Note("Select an authorized APK or AAB. No extraction, installation, execution, network, or signing changes. Inventory and hash comparison are bounded; unsupported or incomplete results are labeled.")
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Button({chooser.launch(arrayOf("*/*"))},enabled=work==null){Text(if(result==null)"Inspect artifact" else "Inspect comparison artifact")}
        if(work!=null)TextButton({work?.cancel()}){Text("Stop")}
    }
    if(message.isNotEmpty())Note(message)
    val now=result?:return
    now.warnings.forEach{Note(it)}
    val tabs=listOf("DEX","Resources","Native","Components","Size")
    tabs.chunked(3).forEach{row->
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            row.forEach{name->FilterChip(view==name,{view=name},{Text(name)})}
        }
    }
    OutlinedTextField(query,{query=it.take(120)},label={Text("Filter current view")},singleLine=true,modifier=Modifier.fillMaxWidth())
    @Composable fun list(lines:List<String>){
        Note(lines.size.toString()+" matching entries (display up to 80).")
        lines.take(80).forEach{line->SelectionContainer{Text(line,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(vertical=3.dp))}}
    }
    when(view){
        "DEX"->{
            Note(now.classes.size.toString()+" classes indexed · "+now.classes.sumOf{it.methods.size}+" methods. Tap one class or filter by class or method signature.")
            if(selected!=null)TextButton({selected=null}){Text("Back to classes")}
            val c=now.classes.firstOrNull{it.name==selected}
            if(c!=null){
                Note(c.name+" · source "+c.source.orEmpty())
                list(c.methods.filter{it.signature.contains(query,true)}.map{it.signature+" · flags 0x"+it.flags.toString(16)})
            }else now.classes.filter{it.name.contains(query,true)||it.methods.any{m->m.signature.contains(query,true)}}.take(80).forEach{
                TextButton({selected=it.name}){Text(it.name+" · "+it.methods.size+" methods")}
            }
        }
        "Resources"->{
            val before=prior
            if(before!=null){
                Note("SHA-256 content comparison; un-hashed resources are explicitly not compared.")
                list(droidCompareResources(before,now).filter{it.path.contains(query,true)}.map{it.kind+" · "+it.path+" · "+(it.oldBytes?:"—")+" → "+(it.newBytes?:"—")+" bytes"})
            }else list(now.resources.filter{it.path.contains(query,true)}.map{it.path+" · "+it.bytes+" bytes · "+(if(it.sha256==null)"not hashed" else "SHA-256 "+it.sha256.take(12))})
        }
        "Native"->list(now.native.filter{it.path.contains(query,true)}.map{
            it.path+" · "+(it.header?.let{elf->elf.bits.toString()+"-bit "+elf.architecture+" · "+if(elf.littleEndian)"LE" else "BE"}?:"invalid ELF")+
                " · "+when(it.matchesAbi){true->"ABI match";false->"ABI mismatch or invalid header";null->"not determined"}
        })
        "Components"->list(components.filter{it.contains(query,true)})
        "Size"->{
            prior?.let{before->Note(droidArtifactSizeComparison(before.size,now.size)+" Compare only fresh builds of the same variant and signing configuration; file selection does not prove source identity or test coverage.")}
            list(droidSizeReport(now).filter{it.contains(query,true)})
        }
    }
}
