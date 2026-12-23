package com.astracode.app

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun ImageAssetPanel(run:DevelopmentRun,owner:CoroutineScope,target:(Bitmap)->Unit) {
    key(run.workspace) {
        val context=LocalContext.current
        val scope=rememberCoroutineScope()
        var open by remember { mutableStateOf(false) }
        var token by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var model by remember { mutableStateOf(imageAssetModels.first()) }
        var size by remember { mutableStateOf(imageAssetSizes.first()) }
        var quality by remember { mutableStateOf("low") }
        var transparent by remember { mutableStateOf(false) }
        var result by remember { mutableStateOf<ImageAssetResult?>(null) }
        var bitmap by remember { mutableStateOf<Bitmap?>(null) }
        var origin by remember { mutableStateOf("") }
        var message by remember { mutableStateOf("") }
        var export by remember { mutableStateOf<ByteArray?>(null) }
        val idle=run.loaded && !run.pending && !run.active && export==null
        val picker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            val bytes=export;export=null
            if(uri!=null && bytes!=null)scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use { it.write(bytes);it.flush() }
                    }
                    message="Generated PNG exported."
                }catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){message="Export failed; check destination."}
            }
        }
        OutlinedButton({open=!open;if(!open)token=""},Modifier.fillMaxWidth(),enabled=idle){Text(if(open)"Close AI asset generator" else "Generate AI image asset")}
        if(open) {
            Note("Generate a fresh icon, illustration or background using the official OpenAI Images API. Requires internet and a compatible separately authorized API key/organization. One PNG per request; charges may apply even if the download fails or is canceled. No retries, files or chat history uploaded. Token is not stored.")
            Row(Modifier.horizontalScroll(rememberScrollState())) { imageAssetModels.forEach { id->
                FilterChip(model==id,{model=id},{Text(id.removePrefix("gpt-image-"))},enabled=idle)
            } }
            Row(Modifier.horizontalScroll(rememberScrollState())) { imageAssetSizes.forEach { id->
                FilterChip(size==id,{size=id},{Text(id)},enabled=idle)
            } }
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                listOf("low","medium","high").forEach { id -> FilterChip(quality==id,{quality=id},{Text(id)},enabled=idle) }
                FilterChip(transparent,{transparent=!transparent},{Text("Transparent")},enabled=idle)
            }
            OutlinedTextField(prompt,{prompt=it.take(4000)},label={Text("Asset description")},enabled=idle)
            OutlinedTextField(token,{token=it.take(4096)},label={Text("OpenAI API key for this request")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),enabled=idle)
            Button({
                val exact=ImageAssetRequest(model,prompt,size,quality,transparent);val key=token;token=""
                run.launch(owner,"Generate reviewed image asset") {
                    require(ChatTool.WEB in enabled())
                    val payload=exact.payload()
                    check(gate.review("Send paid image generation request?",
                        IMAGE_ASSET_ENDPOINT+"\nAPI key included (value hidden). One image. Charges may apply. Exact JSON:\n"+payload,"Generate one PNG"))
                    val candidate=generateImageAsset(exact,key)
                    val preview=withContext(Dispatchers.IO){sampledImage{candidate.png.inputStream()}}
                    result=candidate;bitmap=preview;origin=exact.model+" · "+exact.size+" · "+exact.quality
                    message="Image generated and decoded; no project file changed."
                }
            },enabled=idle && prompt.isNotBlank() && token.isNotBlank()){Text("Review and generate one PNG")}
            bitmap?.let { preview->
                Note("Most recent successful generation: "+origin)
                result?.let { info -> Note("Provider reported tokens: "+(info.totalTokens?.toString()?:"unavailable")+" · output "+(info.outputTokens?.toString()?:"unavailable")+"; this is not an invoice.") }
                Image(preview.asImageBitmap(),"Generated asset",Modifier.fillMaxWidth().heightIn(max=250.dp))
                Row {
                    TextButton({target(preview);message="Image selected as visual target; not sent to another model."},enabled=idle){Text("Use as target")}
                    TextButton({export=result?.png;picker.launch("astra-asset.png")},enabled=idle && result!=null){Text("Export PNG")}
                }
                TextButton({bitmap=null;result=null;origin="";message="In-memory asset cleared."},enabled=idle){Text("Clear asset")}
            }
            if(message.isNotBlank())Note(message)
        }
    }
}
