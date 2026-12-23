package com.astracode.app

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun FigmaImportPanel(run:DevelopmentRun,owner:CoroutineScope,target:(Bitmap)->Unit,hasStaged:Boolean,labels:(List<CanvasItem>)->Unit) {
    key(run.workspace) {
        val importer=remember{FigmaImporter()}
        val context=LocalContext.current
        val scope=rememberCoroutineScope()
        var open by remember { mutableStateOf(false) }
        var file by remember { mutableStateOf("") }
        var node by remember { mutableStateOf("") }
        var token by remember { mutableStateOf("") }
        var design by remember { mutableStateOf<FigmaDesign?>(null) }
        var designOrigin by remember { mutableStateOf("") }
        var imageOrigin by remember { mutableStateOf("") }
        var image by remember { mutableStateOf<Bitmap?>(null) }
        var png by remember { mutableStateOf<ByteArray?>(null) }
        var message by remember { mutableStateOf("") }
        var exportPending by remember { mutableStateOf<ByteArray?>(null) }
        val idle=run.loaded && !run.active && !run.pending && exportPending==null
        val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            val bytes=exportPending;exportPending=null
            if(uri!=null && bytes!=null)scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use { it.write(bytes);it.flush() }
                    }
                    message="Selected PNG exported."
                }catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){message="PNG export failed. Check the selected file."}
            }
        }
        OutlinedButton({open=!open;if(!open)token=""},Modifier.fillMaxWidth(),enabled=idle){Text(if(open)"Close Figma import" else "Import from Figma")}
        if(open) {
            Note("Select an authorized Figma design node. Figma requires internet and a personal token scoped to file_content:read. Token is session input only and cleared for each approved or declined operation. Nothing goes to an AI provider automatically. Design layers are bounded; PNG export uses a separate reviewed asset-host request without your token.")
            OutlinedTextField(file,{file=it.take(1000)},label={Text("Figma design URL / file key")},singleLine=true,enabled=idle)
            OutlinedTextField(node,{node=it.take(40)},label={Text("Node ID (optional with URL)")},singleLine=true,enabled=idle)
            OutlinedTextField(token,{token=it.take(4096)},label={Text("Figma personal token")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),enabled=idle)
            Button({
                val exactFile=file;val exactNode=node;val exactToken=token;token=""
                run.launch(owner,"Import Figma node") {
                    require(ChatTool.WEB in enabled())
                    val selected=figmaSelection(exactFile,exactNode)
                    check(gate.review("Retrieve selected Figma design?",
                        selected.endpoint(false).toString()+"\nPersonal token sent only to api.figma.com (value hidden). Bounded selected node metadata; no project files sent.","Retrieve design"))
                    design=importer.design(selected,exactToken);designOrigin=selected.file+" / "+selected.node
                    message="Imported "+requireNotNull(design).layers.size+" visible layers."
                }
            },enabled=idle && file.isNotBlank() && token.isNotBlank()){Text("Review and retrieve design")}
            Button({
                val exactFile=file;val exactNode=node;val exactToken=token;token=""
                run.launch(owner,"Import Figma PNG") {
                    require(ChatTool.WEB in enabled())
                    val selected=figmaSelection(exactFile,exactNode)
                    check(gate.review("Render selected Figma node?",
                        selected.endpoint(true).toString()+"\nPersonal token sent only to api.figma.com (value hidden). No project files sent.","Render PNG"))
                    val address=importer.renderedAddress(selected,exactToken)
                    check(gate.review("Download rendered asset?",
                        "Selected node "+selected.node+"\nAsset HTTPS host: "+address.host+
                            "\nExact URL checksum: "+contentId(address.toString().toByteArray())+
                            "\nExpiring URL kept in memory; no Figma token sent to asset host. Download maximum 8 MiB.","Download"))
                    require(ChatTool.WEB in enabled())
                    val data=importer.image(address)
                    val bitmap=withContext(Dispatchers.IO){sampledImage{data.inputStream()}}
                    image=bitmap;png=data;imageOrigin=selected.file+" / "+selected.node;message="PNG retrieved and decoded. No file saved or sent to an AI."
                }
            },enabled=idle && file.isNotBlank() && token.isNotBlank()){Text("Review and retrieve PNG")}
            design?.let { result->
                SectionHeading("Imported design layers")
                Note("Selected source: "+designOrigin)
                Note(result.root.title+" · "+result.layers.size+" visible nodes · "+result.omitted+" bounded branches omitted")
                result.layers.take(30).forEach { layer->
                    Note(layer.type+" · "+layer.title+(if(layer.width!=null && layer.height!=null)" · "+layer.width+" × "+layer.height else "")+
                        (if(layer.text.isNotBlank())" · "+layer.text else ""))
                }
                TextButton({
                    val exact=result.labels()
                    run.launch(owner,"Stage Figma text layers") {
                        if(!hasStaged || gate.review("Replace prior staged components?","Replaces an unimported visual proposal only. No project files changed.","Stage text layers")) {
                            labels(exact);message="Text-layer draft staged for explicit component canvas import."
                        }
                    }
                },
                    enabled=idle && result.labels().isNotEmpty()){Text("Stage text layers for canvas")}
            }
            image?.let { bitmap ->
                Note("Rendered source: "+imageOrigin)
                Image(bitmap.asImageBitmap(),"Imported Figma PNG",Modifier.fillMaxWidth().heightIn(max=250.dp))
                Row {
                    TextButton({target(bitmap);message="PNG selected as visual target. No AI request made."},enabled=idle){Text("Use as target")}
                    TextButton({exportPending=png;exporter.launch("figma-node.png")},enabled=idle && png!=null){Text("Export PNG")}
                }
            }
            TextButton({design=null;image=null;png=null;token="";designOrigin="";imageOrigin="";message="Imported previews cleared."},
                enabled=idle && (design!=null || image!=null)){Text("Clear import")}
            if(message.isNotBlank())Note(message)
        }
    }
}
