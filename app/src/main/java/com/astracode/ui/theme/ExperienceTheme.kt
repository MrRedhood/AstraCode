package com.astracode.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.astracode.app.*

private fun rgb(hex:String)=Color(0xFF000000L or hex.removePrefix("#").toLong(16))
private fun readableOn(hex:String)=if(experienceContrast(hex,"#000000")>=experienceContrast(hex,"#FFFFFF"))Color.Black else Color.White
internal fun experienceColors(base:ColorScheme,x:AstraExperiencePrefs):ColorScheme{
    if(!x.customColors)return base
    val raised=experienceMix(x.surface,x.foreground,.06)
    val primaryContainer=experienceMix(x.surface,x.accent,.18)
    val secondaryContainer=experienceMix(x.surface,x.icon,.14)
    val isDark=experienceLuminance(x.surface)<.35
    return base.copy(
        primary=rgb(x.accent),onPrimary=readableOn(x.accent),primaryContainer=rgb(primaryContainer),onPrimaryContainer=readableOn(primaryContainer),
        secondary=rgb(x.icon),onSecondary=readableOn(x.icon),secondaryContainer=rgb(secondaryContainer),onSecondaryContainer=readableOn(secondaryContainer),
        background=rgb(x.surface),onBackground=rgb(x.foreground),surface=rgb(x.surface),onSurface=rgb(x.foreground),
        surfaceDim=rgb(x.surface),surfaceBright=rgb(raised),surfaceTint=rgb(x.accent),
        surfaceContainerLowest=rgb(x.surface),surfaceContainerLow=rgb(x.surface),surfaceContainer=rgb(raised),
        surfaceContainerHigh=rgb(raised),surfaceContainerHighest=rgb(raised),surfaceVariant=rgb(raised),onSurfaceVariant=rgb(x.icon),
        outline=rgb(x.icon),outlineVariant=rgb(experienceMix(x.surface,x.icon,.48)),
        tertiary=if(isDark)Color(0xFFFFD48E) else Color(0xFF714C00),
        onTertiary=if(isDark)Color.Black else Color.White,
        error=if(isDark)Color(0xFFFFADA8) else Color(0xFF9A201B),
        onError=if(isDark)Color.Black else Color.White
    )
}
internal fun experienceTypography(base:Typography,settings:AstraExperiencePrefs,androidScale:Float):Typography{
    val family=when(settings.font){ExperienceFont.SYSTEM->null;ExperienceFont.SERIF->FontFamily.Serif;ExperienceFont.MONOSPACE->FontFamily.Monospace}
    val requested=settings.uiScale/100f
    val multiplier=if(androidScale>1f)requested.coerceAtLeast(1f)else requested
    fun style(old:TextStyle):TextStyle=old.copy(fontFamily=family?:old.fontFamily,fontSize=(old.fontSize.value*multiplier).sp,
        lineHeight=(old.lineHeight.value*multiplier).sp)
    return Typography(style(base.displayLarge),style(base.displayMedium),style(base.displaySmall),
        style(base.headlineLarge),style(base.headlineMedium),style(base.headlineSmall),
        style(base.titleLarge),style(base.titleMedium),style(base.titleSmall),
        style(base.bodyLarge),style(base.bodyMedium),style(base.bodySmall),
        style(base.labelLarge),style(base.labelMedium),style(base.labelSmall))
}
internal fun experienceShapes(base:Shapes,selection:ExperienceShape):Shapes{
    if(selection==ExperienceShape.STANDARD)return base
    val r=selection.radius
    return Shapes(RoundedCornerShape((r/2).coerceAtLeast(1).dp),RoundedCornerShape((r*3/4).coerceAtLeast(1).dp),
        RoundedCornerShape(r.dp),RoundedCornerShape((r+4).dp),RoundedCornerShape((r+8).dp))
}
