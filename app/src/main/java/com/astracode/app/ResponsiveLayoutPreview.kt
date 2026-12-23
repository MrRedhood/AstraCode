package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

internal enum class ResponsiveViewport(val title: String,val width: Int,val height: Int) {
    Phone("Phone",360,800), Tablet("Tablet",800,1200), Folded("Folded phone",375,812), Unfolded("Unfolded foldable",740,800), Landscape("Phone landscape",800,360)
}
internal fun viewportScale(availableWidth: Float,viewport: ResponsiveViewport): Float =
    (availableWidth / viewport.width).coerceIn(.1f,1f)

@Composable
internal fun ResponsiveLayoutPreview(content: @Composable () -> Unit) {
    var viewport by remember { mutableStateOf(ResponsiveViewport.Phone) }
    var fontScale by remember { mutableFloatStateOf(1f) }
    Note("Responsive approximation of the supported saved layout components. Presets emulate logical dimensions and text scale, not actual Android OS, hinge geometry, resource resolution or app logic.")
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        ResponsiveViewport.entries.forEach { profile ->
            FilterChip(viewport == profile,{ viewport=profile },{ Text(profile.title) },modifier=Modifier.testTag("viewport-"+profile.name))
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        listOf(1f,1.3f,2f).forEach { scale ->
            FilterChip(fontScale == scale,{ fontScale=scale },{ Text("Text ${(scale*100).toInt()}%") })
        }
    }
    Note("${viewport.width} × ${viewport.height} dp · Text ${(fontScale*100).toInt()}%")
    val displayDensity = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.TopCenter) {
        val scale = viewportScale(maxWidth.value,viewport)
        val width = (viewport.width*scale).dp
        val height = (viewport.height*scale).dp
        Box(Modifier.size(width,height).clipToBounds().testTag("responsive-layout-frame")) {
            CompositionLocalProvider(LocalDensity provides Density(displayDensity.density*scale,fontScale)) {
                Surface(Modifier.fillMaxSize(),color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { content() }
                }
            }
        }
    }
}
