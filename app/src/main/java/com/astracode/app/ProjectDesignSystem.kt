package com.astracode.app

import kotlin.math.pow

internal data class ProjectThemePalette(
    val primary:String="#315DA8",val onPrimary:String="#FFFFFF",
    val background:String="#F7F8FC",val onBackground:String="#172030",
    val corner:Int=12,val padding:Int=16,val body:Int=16,val heading:Int=24
) {
    init {
        require(listOf(primary,onPrimary,background,onBackground).all { it.matches(Regex("#[0-9A-Fa-f]{6}")) })
        require(corner in 0..32 && padding in 4..32 && body in 12..22 && heading in 20..40 && heading>=body)
    }
    fun contrastRatios()=listOf(designContrast(primary,onPrimary),designContrast(background,onBackground))
    fun acceptable()=contrastRatios().all{it>=4.5}
}
internal fun designLuminance(hex:String):Double {
    require(hex.matches(Regex("#[0-9A-Fa-f]{6}")))
    val rgb=hex.substring(1).toInt(16)
    fun linear(x:Int):Double {
        val channel=x/255.0
        return if(channel<=0.04045)channel/12.92 else ((channel+0.055)/1.055).pow(2.4)
    }
    return .2126*linear(rgb shr 16 and 255)+.7152*linear(rgb shr 8 and 255)+.0722*linear(rgb and 255)
}
internal fun designContrast(first:String,second:String):Double {
    val x=designLuminance(first);val y=designLuminance(second)
    return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
}

internal fun ProjectThemePalette.webDesignSystem():String {
    require(acceptable()) { "Text color contrast must be at least 4.5:1." }
    return """
:root {
  --astra-primary: $primary;
  --astra-on-primary: $onPrimary;
  --astra-background: $background;
  --astra-on-background: $onBackground;
  --astra-radius: ${corner}px;
  --astra-spacing: ${padding}px;
  --astra-body: ${body/16.0}rem;
  --astra-heading: ${heading/16.0}rem;
}
.astra-surface { background: var(--astra-background); color: var(--astra-on-background); padding: var(--astra-spacing); font-size: var(--astra-body); }
.astra-heading { font-size: var(--astra-heading); font-weight: 600; }
.astra-button { background: var(--astra-primary); color: var(--astra-on-primary); padding: var(--astra-spacing); border-radius: var(--astra-radius); border: 0; min-height: 48px; min-width: 48px; font: inherit; }
.astra-button:focus-visible { outline: 2px solid var(--astra-on-background); outline-offset: 3px; }
""".trimStart()
}
internal fun validDesignPackage(name:String)=name.length<=120 && name.split('.').size>=2 &&
    name.split('.').all { it.matches(Regex("[a-z][a-z0-9_]*")) && it !in setOf("as","break","class","continue","do","else","false","for","fun","if","in","interface","is","null","object","package","return","super","this","throw","true","try","typealias","typeof","val","var","when","while") }

internal fun ProjectThemePalette.composeDesignSystem(packageName:String):String {
    require(acceptable()) { "Text color contrast must be at least 4.5:1." }
    require(validDesignPackage(packageName))
    return """
package $packageName

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object AstraDesignTokens {
    val primary = Color(0xFF${primary.substring(1).uppercase()})
    val onPrimary = Color(0xFF${onPrimary.substring(1).uppercase()})
    val background = Color(0xFF${background.substring(1).uppercase()})
    val onBackground = Color(0xFF${onBackground.substring(1).uppercase()})
    val radius = ${corner}.dp
    val spacing = ${padding}.dp
}

@Composable
fun AstraProjectTheme(content: @Composable () -> Unit) {
    val t = AstraDesignTokens
    MaterialTheme(
        colorScheme = lightColorScheme(primary = t.primary, onPrimary = t.onPrimary,
            background = t.background, onBackground = t.onBackground,
            surface = t.background, onSurface = t.onBackground),
        typography = Typography(bodyLarge = TextStyle(fontSize = ${body}.sp),
            headlineSmall = TextStyle(fontSize = ${heading}.sp, fontWeight = FontWeight.SemiBold)),
        shapes = Shapes(medium = RoundedCornerShape(t.radius)),
        content = content
    )
}

@Composable
fun AstraProjectButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick = onClick, modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(AstraDesignTokens.spacing)) {
        Text(label)
    }
}

@Composable
fun AstraProjectHeading(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier = modifier, style = MaterialTheme.typography.headlineSmall)
}
""".trimStart()
}
