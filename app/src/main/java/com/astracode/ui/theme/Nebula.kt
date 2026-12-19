package com.astracode.ui.theme

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

val Iris = Color(0xFFAA5AFF)
val Lilac = Color(0xFFE6B9FF)
val Aurora = Color(0xFF67DFFF)
val Mint = Color(0xFF59E8A1)
val Nova = Brush.linearGradient(listOf(Color(0xFFCC80FF), Color(0xFF9B42EF), Color(0xFF6547E0)))

@Composable
fun AstraMark(modifier: Modifier = Modifier.size(28.dp)) {
    Canvas(modifier) {
        val w = size.width / 100f
        val h = size.height / 100f
        fun facet(vararg points: Pair<Int,Int>, colors: List<Color>) {
            val path = Path().apply {
                points.forEachIndexed { i, p -> if (i == 0) moveTo(w*p.first, h*p.second) else lineTo(w*p.first, h*p.second) }
                close()
            }
            drawPath(path, Brush.linearGradient(colors, Offset(w*38,h*5),Offset(w*63,h*94)))
        }
        drawCircle(Brush.radialGradient(listOf(Iris.copy(.36f), Color.Transparent)))
        facet(2 to 94, 48 to 6, 52 to 6, 61 to 28, 22 to 87, colors = listOf(Color.White, Color(0xFF9150EA), Color(0xFFFFB3FD)))
        facet(48 to 6, 52 to 6, 98 to 94, 79 to 88, 50 to 33, colors = listOf(Color.White, Color(0xFFB59AFF), Color(0xFF6053FA)))
        facet(28 to 80, 47 to 59, 68 to 53, 83 to 81, 60 to 72, 43 to 73, colors = listOf(Iris, Color(0xFF7952FA), Lilac))
    }
}

@Composable
fun Brand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AstraMark()
        Text("AstraCode", fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1)
        Text("Beta", color = Lilac, fontSize = 10.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.background(Color(0xFF39196D), RoundedCornerShape(9.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
    }
}

/** Draw the horizon at the screen's own resolution, independent of status bars. */
@Composable
fun Sky(modifier: Modifier = Modifier, planet: Boolean = false) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val orbit = Path().apply {
            moveTo(-w*.08f,h*.88f)
            cubicTo(w*.27f,h*.87f,w*.59f,h*.76f,w*.77f,-h*.19f)
        }
        fun glow(path: Path, brush: Brush) {
            for (i in 1..12) drawPath(path, brush, alpha = .042f, style = Stroke((i*i/2f+1).dp.toPx()))
            drawPath(path, brush, style = Stroke(.85.dp.toPx()))
        }
        drawRect(Brush.radialGradient(listOf(Color(0xFF271343),Color.Transparent), Offset(w*.35f,-h*.02f),w*.55f))
        glow(orbit, Brush.horizontalGradient(0f to Color.Transparent, .35f to Color(0x337039E9), .63f to Iris, .75f to Lilac))
        if (planet) {
            val rim = Path().apply {
                moveTo(-w*.06f,h*.96f)
                cubicTo(w*.23f,h*.52f,w*.68f,h*.18f,w*1.06f,h*.78f)
            }
            val fill = Path().apply {
                addPath(rim)
                lineTo(w*1.1f, h)
                lineTo(-w*.1f, h)
                close()
            }
            drawPath(fill, Brush.verticalGradient(listOf(Color(0xFF5639E0),Color(0xFF171248),Color(0xFF090A18))))
            glow(rim, Brush.horizontalGradient(0f to Color.Transparent,.4f to Color(0xFF8256FF),.65f to Aurora,.86f to Color(0xFF3260E5),1f to Color.Transparent))
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent,Color(0xFF080812)), startY = h*.56f))
    }
}

fun Modifier.glass(active: Boolean = false, tint: Color = Iris, radius: Int = 14): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    val border = if (active) listOf(Color(0xFFF5CEFF), tint, Color(0xFFA375FF))
        else listOf(tint.copy(.48f),Color(0x66484069),tint.copy(.27f))
    val wash = if (active) listOf(tint.copy(.72f),tint.copy(.23f),tint.copy(.39f))
        else listOf(tint.copy(.125f),Color(0x18181236),tint.copy(.045f))
    return clip(shape).background(Color(0xED100F1E)).background(Brush.linearGradient(wash))
        .border(1.dp, Brush.linearGradient(border), shape)
}

@Composable
fun StudioTitle(title: String, icon: ImageVector, subtitle: String? = null, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).glass(radius = 11), contentAlignment = Alignment.Center) { Icon(icon,null,tint = Lilac) }
        Column {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}
