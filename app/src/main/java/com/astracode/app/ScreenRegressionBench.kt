package com.astracode.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ScreenBaselineSlot = "screen-regression"

@Composable
internal fun ScreenRegressionBench(workspace: String, reference: Bitmap?, current: Bitmap?, busy: Boolean) {
    val context = LocalContext.current
    val records = remember(context,workspace) { ProjectRecords(context,workspace) }
    val scope = rememberCoroutineScope()
    var baseline by remember(records) { mutableStateOf<ScreenPixelBaseline?>(null) }
    var loading by remember(records) { mutableStateOf(true) }
    var message by remember(records) { mutableStateOf("") }
    var operationsReady by remember(records) { mutableStateOf(false) }
    var confirmation by remember(records) { mutableStateOf<String?>(null) }
    var baselineResult by remember(records) { mutableStateOf<ScreenPixelBaseline.Comparison?>(null) }
    var tolerance by remember(records) { mutableIntStateOf(1) }

    LaunchedEffect(records) {
        try {
            baseline = withContext(Dispatchers.IO) { ScreenPixelBaseline.decode(records.read(ScreenBaselineSlot)) }
            operationsReady = true
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { message = "Saved baseline could not be read." }
        finally { loading = false }
    }

    fun write(image: Bitmap?) {
        loading = true
        message = ""
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    val sample = image?.let { ScreenPixelBaseline.sample(it.width,it.height,it::getPixel) }
                    records.save(ScreenBaselineSlot,sample?.record().orEmpty())
                    sample
                }
                baseline = saved
                operationsReady = true
                message = if (saved != null) "Baseline saved" else "Baseline removed"
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { message = "Could not update the baseline." }
            finally { loading = false }
        }
    }

    LaunchedEffect(baseline,current) {
        baselineResult = null
        val saved = baseline ?: return@LaunchedEffect
        val image = current ?: return@LaunchedEffect
        baselineResult = withContext(Dispatchers.Default) {
            saved.compare(ScreenPixelBaseline.sample(image.width,image.height,image::getPixel))
        }
    }

    SectionHeading("Offline screenshot regression")
    Note("Save a private sample of the target, then select a current image. The comparison never uses a model. Samples can miss small details.")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(onClick = {
            if (baseline != null) confirmation = "Replace baseline" else write(reference)
        }, enabled = operationsReady && !busy && !loading && reference != null,
            modifier = Modifier.testTag("save-screen-baseline")) {
            Text(if (baseline == null) "Save target as baseline" else "Replace baseline")
        }
        if (baseline != null || !operationsReady && !loading) TextButton(onClick = { confirmation = "Remove baseline" },enabled = !loading && !busy) {
            Text("Remove baseline")
        }
    }
    if (baseline != null) {
        Note("Allowed changed samples")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (value in listOf(0,1,3,5)) FilterChip(tolerance == value,{ tolerance = value },{ Text("$value%") })
        }
        val result = baselineResult
        if (result == null && current == null) Note("Select a current image to compare.")
        if (result != null) {
            val amount = String.format(Locale.US,"%.2f%%",result.basisPoints/100.0)
            val label = when {
                !result.matchingSize -> "Review · image dimensions changed"
                result.passes(tolerance) -> "Within threshold"
                else -> "Review · above threshold"
            }
            Text("$label · $amount changed samples",modifier = Modifier.testTag("screen-regression-result"),
                style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (message.isNotBlank()) Note(message)
    confirmation?.let { action ->
        AlertDialog(onDismissRequest = { confirmation = null },title = { Text(action) },
            text = { Text("This affects only the saved baseline for this workspace.") },
            confirmButton = { TextButton(onClick = {
                confirmation = null
                if (action == "Remove baseline") write(null) else reference?.let(::write)
            }) { Text(action) } },
            dismissButton = { TextButton({ confirmation = null }) { Text("Cancel") } })
    }
}
