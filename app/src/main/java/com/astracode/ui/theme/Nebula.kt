package com.astracode.ui.theme

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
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

// Stable public color and modifier names used by existing screens and saved layout profiles.
val Iris = Color(0xFFF1BC90)
val Lilac = Color(0xFFF7CEA9)
val Aurora = Color(0xFF8DD8E4)
val Mint = Color(0xFF8DE1C4)
// Dark copper fill maintains legible white labels/icons.
val Nova = Brush.linearGradient(listOf(Color(0xFF80502E), Color(0xFF61422C), Color(0xFF344343)))

@Composable
fun AstraMark(modifier: Modifier = Modifier.size(28.dp)) {
    val ink = MaterialTheme.colorScheme.primary
    val signal = MaterialTheme.colorScheme.secondary
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val t = minOf(w,h) * .105f
        fun p(x: Float,y: Float) = Offset(w*x,h*y)
        // Two open drafting brackets and a diagonal path suggest the letter A and code.
        val left = Path().apply { moveTo(w*.33f,h*.13f); lineTo(w*.12f,h*.13f)
            lineTo(w*.04f,h*.30f); lineTo(w*.04f,h*.85f); lineTo(w*.26f,h*.85f) }
        val right = Path().apply { moveTo(w*.67f,h*.13f); lineTo(w*.88f,h*.13f)
            lineTo(w*.96f,h*.30f); lineTo(w*.96f,h*.85f); lineTo(w*.74f,h*.85f) }
        drawPath(left,ink,style=androidx.compose.ui.graphics.drawscope.Stroke(t,cap=StrokeCap.Square,join=StrokeJoin.Bevel))
        drawPath(right,ink,style=androidx.compose.ui.graphics.drawscope.Stroke(t,cap=StrokeCap.Square,join=StrokeJoin.Bevel))
        drawLine(signal,p(.30f,.72f),p(.60f,.27f),t,StrokeCap.Square)
        drawLine(signal,p(.60f,.27f),p(.75f,.57f),t,StrokeCap.Square)
        drawLine(ink,p(.43f,.56f),p(.68f,.56f),t*.72f,StrokeCap.Square)
        drawCircle(ink,radius=t*.48f,center=p(.61f,.89f))
    }
}

@Composable
fun Brand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AstraMark()
        Text("AstraCode", fontWeight = FontWeight.Bold, fontSize = 17.sp, letterSpacing = (-.25).sp, maxLines = 1)
    }
}

/** Sparse, static blueprint rails. No animation, blur or multi-pass glow in the workspace shell. */
@Composable
fun Sky(modifier: Modifier = Modifier, planet: Boolean = false) {
    if(com.astracode.app.LocalAstraExperience.current.focus)return
    val scheme = MaterialTheme.colorScheme
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        drawRect(Brush.verticalGradient(listOf(scheme.surfaceContainerLow, scheme.background)))
        val grid = scheme.outline.copy(alpha = .18f)
        val spacing = 30.dp.toPx()
        var gx = spacing
        while (gx < w) { drawLine(grid,Offset(gx,0f),Offset(gx,h*.64f),strokeWidth=.6.dp.toPx()); gx += spacing }
        var gy = spacing
        while (gy < h*.64f) { drawLine(grid,Offset(0f,gy),Offset(w,gy),strokeWidth=.6.dp.toPx()); gy += spacing }
        // A compact corner trace; home gets a longer path, never a new stack of effects.
        val edge = Path().apply {
            moveTo(w*.76f,0f); lineTo(w*.93f,0f); lineTo(w*.99f,h*.18f)
            lineTo(w*.99f,h*(if(planet) .65f else .43f)); lineTo(w*.94f,h*(if(planet) .78f else .58f))
        }
        drawPath(edge,scheme.primary.copy(alpha=.45f),style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        drawCircle(scheme.secondary.copy(alpha=.6f),radius=2.dp.toPx(),center=Offset(w*.94f,h*(if(planet) .78f else .58f)))
    }
}

/**
 * Shared Blueprint panel frame. Keep the modifier contract so existing offline screen
 * layouts and controls are still reusable. Respect the selected/custom theme; only
 * explicit category tints alter the accent. Two simple surfaces replace the old glow.
 */
fun Modifier.glass(active: Boolean = false, tint: Color = Iris, radius: Int = 14): Modifier = composed {
    val scheme = MaterialTheme.colorScheme
    val setting = com.astracode.app.LocalAstraExperience.current.shape
    val shape = if (setting == com.astracode.app.ExperienceShape.STANDARD)
        CutCornerShape(topEnd = radius.coerceAtLeast(0).dp, bottomStart = (radius/2).coerceAtLeast(0).dp)
        else RoundedCornerShape(minOf(setting.radius, if(setting==com.astracode.app.ExperienceShape.ROUND)radius.coerceAtLeast(0)*2 else radius.coerceAtLeast(0)).dp)
    val accent = if (tint == Iris) scheme.primary else tint
    val fill = if(active) lerp(scheme.surfaceContainerHigh,accent,.12f) else scheme.surfaceContainerLow
    val edge = if(active) accent else lerp(scheme.outlineVariant,accent,.18f)
    this.clip(shape).background(fill).border(1.dp,edge,shape)
}

/** A small index rule followed by an ordinary, readable label. */
@Composable
fun BlueprintLabel(text: String, modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.secondary) {
    Row(modifier,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(18.dp).height(2.dp).background(accent))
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
        Box(Modifier.width(4.dp).height(23.dp).background(MaterialTheme.colorScheme.primary))
    }
}
