package com.astracode.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Shared optional transition policy: keep the actual content and semantics when motion is reduced. */
@Composable
internal fun <T> AstraMotionContent(target:T,modifier:Modifier=Modifier,label:String="",content:@Composable (T)->Unit){
    if(LocalAstraMotionAllowed.current)AnimatedContent(target,modifier,label=label){content(it)}
    else Box(modifier){content(target)}
}
