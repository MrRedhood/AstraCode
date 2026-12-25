package com.astracode.ui.theme

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

// Stable public aliases retained for existing screens and saved layout profiles.
val Iris = AtelierChampagne
val Lilac = Color(0xFFB6D2FF)
val Aurora = AtelierSage
// Green remains reserved for successful operations, rather than the app accent.
val Mint = Color(0xFF80D6AA)
// Deep sapphire action fill: white labels and symbols remain legible.
val Nova = Brush.linearGradient(listOf(Color(0xFF294775), Color(0xFF24395B), Color(0xFF1D2B43)))

@Composable
fun AstraMark(modifier: Modifier = Modifier.size(28.dp)) {
    val ink = MaterialTheme.colorScheme.primary
    val signal = MaterialTheme.colorScheme.secondary
    val darkerFace = lerp(ink, MaterialTheme.colorScheme.surfaceContainerHigh, .18f)
    Canvas(modifier) {
        // Same cut sapphire A + terminal underline silhouette as the launcher.
        // Fill paths, not thin strokes, so it reads even on a compact toolbar.
        val unit = minOf(size.width, size.height) / 64f
        fun p(x: Float, y: Float) = Offset(
            size.width / 2f + (x - 54f) * unit,
            size.height / 2f + (y - 54f) * unit,
        )
        fun facet(vararg vertices: Pair<Float, Float>) = Path().apply {
            val first = p(vertices.first().first, vertices.first().second)
            moveTo(first.x, first.y)
            vertices.drop(1).forEach { (x, y) ->
                val point = p(x, y)
                lineTo(point.x, point.y)
            }
            close()
        }
        drawPath(facet(27f to 70f, 47f to 30f, 57f to 30f, 37f to 70f), ink)
        drawPath(facet(57f to 30f, 81f to 70f, 70f to 70f, 52f to 40f), darkerFace)
        drawPath(facet(43f to 54f, 62f to 54f, 66f to 62f, 39f to 62f), signal)
        drawPath(facet(43f to 76f, 64f to 76f, 64f to 80f, 43f to 80f), ink)
        drawPath(facet(68f to 76f, 73f to 76f, 73f to 80f, 68f to 80f), signal)
    }
}

@Composable
fun Brand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AstraMark()
        Text("AstraCode", fontWeight = FontWeight.Bold, fontSize = 17.sp, letterSpacing = (-.25).sp, maxLines = 1)
    }
}

/** Quiet, static sapphire facets. No blur, animation, or full-screen glow. */
@Composable
fun Sky(modifier: Modifier = Modifier, planet: Boolean = false) {
    if (com.astracode.app.LocalAstraExperience.current.focus) return
    val scheme = MaterialTheme.colorScheme
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        drawRect(Brush.verticalGradient(listOf(scheme.surfaceContainerLow, scheme.background)))
        // A single faceted corner replaces the former blueprint grid.
        val facet = Path().apply {
            moveTo(w * .66f, 0f)
            lineTo(w, 0f)
            lineTo(w, h * (if (planet) .82f else .56f))
            lineTo(w * .89f, h * .30f)
            close()
        }
        drawPath(facet, scheme.primary.copy(alpha = .055f))
        val edge = Path().apply {
            moveTo(w * .73f, 0f)
            lineTo(w * .90f, h * .30f)
            lineTo(w, h * (if (planet) .76f else .49f))
        }
        drawPath(edge, scheme.primary.copy(alpha = .26f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        drawLine(scheme.secondary.copy(alpha = .48f),
            Offset(w * .73f, 0f), Offset(w * .80f, 0f), 1.5.dp.toPx(), StrokeCap.Round)
    }
}

/**
 * Shared Sapphire panel frame. Keep the modifier contract and shape preferences.
 * Selected cards get a real tonal accent, inactive cards use a quiet border.
 * A single flat fill avoids costly blur effects on mobile.
 */
fun Modifier.glass(active: Boolean = false, tint: Color = Iris, radius: Int = 14): Modifier = composed {
    val scheme = MaterialTheme.colorScheme
    val setting = com.astracode.app.LocalAstraExperience.current.shape
    val shape = RoundedCornerShape(when(setting) {
        com.astracode.app.ExperienceShape.STANDARD -> radius.coerceAtLeast(0)
        com.astracode.app.ExperienceShape.SHARP -> minOf(3,radius.coerceAtLeast(0))
        com.astracode.app.ExperienceShape.ROUND -> minOf(28,radius.coerceAtLeast(0)*2)
    }.dp)
    val accent = if (tint == Iris) scheme.primary else tint
    val fill = if (active) lerp(scheme.surfaceContainerHigh, accent, .13f) else scheme.surfaceContainer
    val edge = if (active) accent else scheme.outlineVariant
    this.clip(shape).background(fill).border(1.dp,edge,shape)
}

/** A small ice-blue index mark followed by a readable section label. */
@Composable
fun BlueprintLabel(text: String, modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.secondary) {
    Row(modifier,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.width(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.size(5.dp).background(accent, RoundedCornerShape(1.dp)))
            Box(Modifier.width(10.dp).height(1.dp).background(accent.copy(alpha = .65f)))
        }
        Text(text,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun StudioTitle(title: String, icon: ImageVector, subtitle: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).glass(radius = 10), contentAlignment = Alignment.Center) { Icon(icon,null,tint = MaterialTheme.colorScheme.secondary) }
        Column(Modifier.weight(1f)) {
            Text(title,style=MaterialTheme.typography.titleLarge)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
        }
        Box(Modifier.width(3.dp).height(23.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
    }
}
