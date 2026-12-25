package com.astracode.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.app.LocalAstraMotionAllowed
import com.astracode.ui.models.AtelierDuplicateGroup
import com.astracode.ui.models.AtelierPreview
import com.astracode.ui.models.AtelierSearchResult

@Composable
fun SearchScreen(
    modifier: Modifier = Modifier,
    hits: List<AtelierSearchResult>,
    busy: Boolean,
    statusMessage: String?,
    duplicates: List<AtelierDuplicateGroup>,
    duplicatesScanned: Boolean,
    skippedDuplicateFiles: Int,
    preview: AtelierPreview?,
    onSearch: (String, String, String, String, Boolean) -> Unit,
    onFindDuplicates: () -> Unit,
    onOpenPath: (String) -> Unit,
    onPreviewPath: (String) -> Unit,
    onClosePreview: () -> Unit,
) {
    val filters = remember { androidx.compose.runtime.mutableStateOf(false) }
    val query = remember { androidx.compose.runtime.mutableStateOf("") }
    val extension = remember { androidx.compose.runtime.mutableStateOf("") }
    val minimumSize = remember { androidx.compose.runtime.mutableStateOf("") }
    val maximumSize = remember { androidx.compose.runtime.mutableStateOf("") }
    val includeHidden = remember { androidx.compose.runtime.mutableStateOf(false) }
    val previewBitmap = remember(preview?.imageBytes) {
        preview?.imageBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    val colors=MaterialTheme.colorScheme
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    fun dismissInput(){focus.clearFocus(force=true);keyboard?.hide()}
    fun submitSearch(){
        if(!busy){dismissInput();onSearch(query.value,extension.value,minimumSize.value,maximumSize.value,includeHidden.value)}
    }
    Column(
        modifier = modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            SearchIconPlate(Icons.Outlined.Search,primary=true)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text("Search & inspect", color=colors.onSurface,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                Text("Find files in the current workspace.",color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            }
        }
        SearchCard(featured=true) {
            OutlinedTextField(
                value=query.value,onValueChange={query.value=it},
                modifier=Modifier.fillMaxWidth().testTag("workspace-search-query"),
                leadingIcon={Icon(Icons.Outlined.Search,null,tint=colors.secondary)},
                label={Text("Name or path contains")},singleLine=true,shape=RoundedCornerShape(12.dp),
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={submitSearch()}),
            )
            FilterChip(
                selected=filters.value,onClick={dismissInput();filters.value=!filters.value},
                leadingIcon={Icon(Icons.Outlined.Tune,null)},
                label={Text(if(filters.value)"Hide filters" else "File type & size")},
                modifier=Modifier.heightIn(min=48.dp).testTag("workspace-search-filters"),
            )
            if(filters.value) {
                OutlinedTextField(
                    value=extension.value,onValueChange={extension.value=it.removePrefix(".")},
                    modifier=Modifier.fillMaxWidth().testTag("workspace-search-extension"),
                    label={Text("Extension (optional, e.g. kt)")},singleLine=true,shape=RoundedCornerShape(12.dp),
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={dismissInput()}),
                )
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val narrow=maxWidth/LocalDensity.current.fontScale.coerceAtLeast(1f)<280.dp
                    if(narrow) Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        SearchSizeField(minimumSize.value,{minimumSize.value=it},"Min bytes","workspace-search-min",Modifier.fillMaxWidth())
                        SearchSizeField(maximumSize.value,{maximumSize.value=it},"Max bytes","workspace-search-max",Modifier.fillMaxWidth())
                    } else Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        SearchSizeField(minimumSize.value,{minimumSize.value=it},"Min bytes","workspace-search-min",Modifier.weight(1f))
                        SearchSizeField(maximumSize.value,{maximumSize.value=it},"Max bytes","workspace-search-max",Modifier.weight(1f))
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked=includeHidden.value,onCheckedChange={includeHidden.value=it},
                        modifier=Modifier.testTag("workspace-search-hidden"))
                    Text("Include hidden files and folders",color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,
                        modifier=Modifier.weight(1f))
                }
            }
            Button(
                onClick={submitSearch()},
                enabled=!busy,
                shape=RoundedCornerShape(14.dp),
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("workspace-search-submit"),
            ) { IconSearchLabel("Search workspace") }
            if(busy) {
                Text("Workspace operation in progress",color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                if(LocalAstraMotionAllowed.current) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp),color=colors.secondary)
            }
        }
        if(!statusMessage.isNullOrBlank()) {
            Surface(color=colors.surfaceContainerLow,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth()) {
                Text(statusMessage,color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(10.dp))
            }
        }
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("RESULTS",color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelMedium,modifier=Modifier.weight(1f))
                Surface(color=colors.secondaryContainer,shape=RoundedCornerShape(9.dp)) {
                    Text(hits.size.toString(),color=colors.onSecondaryContainer,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(horizontal=11.dp,vertical=5.dp))
                }
            }
            if(hits.isEmpty()&&!statusMessage.isNullOrBlank()&&!busy) {
                SearchCard {
                    Text("No matching items yet. Refine the query or search again.",color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                }
            }
            hits.forEach { hit ->
                SearchCard {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        SearchIconPlate(Icons.Outlined.Description)
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Text(hit.name,color=colors.onSurface,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(hit.path,color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    Text(hit.kind+" · "+formatSize(hit.sizeBytes)+if(hit.modifiedLabel.isNotBlank())" · "+hit.modifiedLabel else "",
                        color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick={dismissInput();onPreviewPath(hit.path)},enabled=!busy,
                            modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("workspace-search-preview-"+hit.path),
                            shape=RoundedCornerShape(12.dp),contentPadding=androidx.compose.foundation.layout.PaddingValues(horizontal=6.dp,vertical=8.dp)) {
                            Text("Preview")
                        }
                        Button(onClick={dismissInput();onOpenPath(hit.path)},enabled=!busy,
                            modifier=Modifier.weight(1f).heightIn(min=48.dp).testTag("workspace-search-open-"+hit.path),
                            shape=RoundedCornerShape(12.dp),contentPadding=androidx.compose.foundation.layout.PaddingValues(horizontal=6.dp,vertical=8.dp)) {
                            Text("Open")
                        }
                    }
                }
                // Keep the read-only preview next to its actual result rather than
                // below an unrelated duplicate scan; the existing close action remains.
                if(preview!=null&&preview.path==hit.path) SearchPreviewCard(preview,previewBitmap,onClosePreview)
            }
            if(preview!=null&&hits.none{it.path==preview.path}) SearchPreviewCard(preview,previewBitmap,onClosePreview)
        }
        SearchCard(featured=true) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                SearchIconPlate(Icons.Outlined.ContentCopy)
                Text("Exact duplicate analysis",color=colors.onSurface,style=MaterialTheme.typography.titleMedium,
                    fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
            }
            Text("Files are grouped by SHA-256 hash. Nothing is deleted automatically.",color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={dismissInput();onFindDuplicates()},enabled=!busy,shape=RoundedCornerShape(14.dp),
                modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("workspace-search-duplicates")) {
                Text(if(busy)"Scanning…" else "Scan for duplicates")
            }
            if(duplicatesScanned&&duplicates.isEmpty()) {
                Text("No exact duplicate groups found. Files skipped: $skippedDuplicateFiles.",color=colors.secondary,style=MaterialTheme.typography.bodySmall)
            }
            duplicates.forEachIndexed { index,group ->
                Surface(color=colors.surfaceContainerLowest,shape=RoundedCornerShape(12.dp),
                    border=BorderStroke(1.dp,colors.outlineVariant),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text("Group ${index+1} · ${formatSize(group.sizeBytes)} each",color=colors.onSurface,fontWeight=FontWeight.SemiBold)
                        Text(group.sha256,color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                        group.paths.forEach { path ->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(path,color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,modifier=Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                                TextButton(onClick={onOpenPath(path)},enabled=!busy,modifier=Modifier.heightIn(min=48.dp)) { Text("Open") }
                            }
                        }
                    }
                }
            }
            if(duplicatesScanned) Text("Files skipped during scan: $skippedDuplicateFiles",color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SearchSizeField(value:String,onChange:(String)->Unit,label:String,tag:String,modifier:Modifier) {
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    OutlinedTextField(value=value,onValueChange={onChange(it.filter(Char::isDigit))},modifier=modifier.testTag(tag),
        label={Text(label)},singleLine=true,shape=RoundedCornerShape(12.dp),
        keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={focus.clearFocus(force=true);keyboard?.hide()}))
}

@Composable
private fun SearchCard(featured:Boolean=false,content:@Composable ColumnScope.()->Unit) {
    val colors=MaterialTheme.colorScheme
    Surface(color=if(featured)colors.surfaceContainer else colors.surfaceContainerLow,
        shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,colors.outlineVariant),modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}

@Composable
private fun SearchIconPlate(icon:androidx.compose.ui.graphics.vector.ImageVector,primary:Boolean=false) {
    val colors=MaterialTheme.colorScheme
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
        .background(if(primary)colors.primaryContainer else colors.surfaceContainerHigh),contentAlignment=Alignment.Center) {
        Icon(icon,null,tint=if(primary)colors.onPrimaryContainer else colors.secondary,modifier=Modifier.size(20.dp))
    }
}

@Composable
private fun SearchPreviewCard(item:AtelierPreview,bitmap:ImageBitmap?,onClose:()->Unit) {
    val colors=MaterialTheme.colorScheme
    SearchCard(featured=true) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Visibility,null,tint=colors.secondary)
            Text("READ-ONLY PREVIEW",color=colors.secondary,style=MaterialTheme.typography.labelMedium)
        }
        Text(item.path,color=colors.onSurface,fontWeight=FontWeight.SemiBold)
        Text(item.message,color=colors.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
        if(bitmap!=null) Image(bitmap=bitmap,contentDescription="Read-only preview of ${item.path}",modifier=Modifier.fillMaxWidth().heightIn(max=260.dp))
        else if(item.text!=null) Text(item.text.take(12000),color=colors.onSurface,style=MaterialTheme.typography.bodySmall)
        TextButton(onClick=onClose,modifier=Modifier.heightIn(min=48.dp).testTag("workspace-search-close-preview")){Text("Close preview")}
    }
}

@Composable
private fun IconSearchLabel(label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Icon(Icons.Outlined.Search, contentDescription = null)
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}
