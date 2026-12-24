package com.astracode.app

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Measured bottom bar, not a floating overlay; never intercepts the editor or system edge gestures. */
@Composable
internal fun AstraTouchBottomBar(settings:AstraExperiencePrefs,modal:Boolean,editorOpen:Boolean,
    explorerOpen:Boolean,canSave:Boolean,menu:()->Unit,tree:()->Unit,search:()->Unit,save:()->Unit,
    home:()->Unit,normalNav:@Composable ()->Unit){
    val keyboardOpen=WindowInsets.ime.getBottom(LocalDensity.current)>0
    val showReach=settings.reach!=ExperienceReach.OFF&&!modal&&!keyboardOpen&&(editorOpen||explorerOpen)
    Column(Modifier.fillMaxWidth()){
        if(showReach){
            Surface(color=MaterialTheme.colorScheme.surface,tonalElevation=2.dp,
                modifier=Modifier.fillMaxWidth().then(if(editorOpen)Modifier.navigationBarsPadding() else Modifier)){
                AstraTouchReachRow(settings,editorOpen,canSave,menu,tree,search,save,home)
            }
        }
        if(!editorOpen)normalNav()
    }
}

@Composable
internal fun AstraTouchReachRow(settings:AstraExperiencePrefs,editorOpen:Boolean,canSave:Boolean,
    menu:()->Unit,tree:()->Unit,search:()->Unit,save:()->Unit,home:()->Unit){
    // Hand preference is physical left/right and independent of interface writing direction.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr){
        Row(Modifier.fillMaxWidth().testTag("astra-touch-reach-row"),
            horizontalArrangement=if(settings.reach==ExperienceReach.LEFT)Arrangement.Start else Arrangement.End,
            verticalAlignment=Alignment.CenterVertically){
            val filled=settings.navigationIcons==ExperienceNavigationIcons.FILLED
            ReachControl("astra-reach-menu","Reach menu",if(filled)Icons.Filled.Menu else Icons.Outlined.Menu,true,settings.touchHaptic,menu)
            ReachControl("astra-reach-tree","Reach workspace tree",if(filled)Icons.Filled.AccountTree else Icons.Outlined.AccountTree,true,settings.touchHaptic,tree)
            ReachControl("astra-reach-search","Reach search",if(filled)Icons.Filled.Search else Icons.Outlined.Search,true,settings.touchHaptic,search)
            if(editorOpen)ReachControl("astra-reach-save","Reach save",if(filled)Icons.Filled.Save else Icons.Outlined.Save,canSave,settings.touchHaptic,save)
            else ReachControl("astra-reach-home","Reach home",if(filled)Icons.Filled.Home else Icons.Outlined.Home,true,settings.touchHaptic,home)
        }
    }
}

@Composable
private fun ReachControl(tag:String,label:String,icon:ImageVector,enabled:Boolean,haptic:Boolean,action:()->Unit){
    val view=LocalView.current
    IconButton(onClick={
        if(haptic)view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        action()
    },enabled=enabled,modifier=Modifier.size(48.dp).testTag(tag)){Icon(icon,label)}
}

/** Observe only non-pressed mouse/stylus movement; do not consume native pointer events. */
internal fun Modifier.astraMinimapHover(enabled:Boolean,lines:Int,preview:(Int?)->Unit):Modifier =
    if(!enabled)this else pointerInput(lines,preview){
        try{
            awaitPointerEventScope{
                while(true){
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    val pointer=event.changes.firstOrNull{!it.pressed&&
                        (it.type==PointerType.Mouse||it.type==PointerType.Stylus||it.type==PointerType.Eraser)}
                    preview(if(pointer!=null && (event.type==PointerEventType.Enter||event.type==PointerEventType.Move)
                        && pointer.position.y in 0f..size.height.toFloat() && pointer.position.x in 0f..size.width.toFloat())
                        minimapLineAt(pointer.position.y,size.height.toFloat(),lines) else null)
                }
            }
        }finally{preview(null)}
    }
