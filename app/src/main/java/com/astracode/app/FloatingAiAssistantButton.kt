package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FloatingAiAssistantButton(
    preferences: SharedPreferences,
    homeMark: androidx.compose.ui.geometry.Rect? = null,
    modifier: Modifier = Modifier,
    activity: UserBotActivity = UserBotActivity.Idle,
    activityStamp: Any? = null,
    activeAi: Expression? = null,
    idleGestures: Boolean = true,
    idleSequence: List<IdlePoseBeat> = defaultIdlePoseSequence,
    accentColor: Color = RobotAccent.Mint.color,
    accessory: RobotAccessory = RobotAccessory.None,
    noticeRows:List<BotNoticeRow> = emptyList(),
    onOpenNotice:(BotNoticeRow)->Unit={},
    actualPose:MascotPose?=null,
    onOpenChat: (TransformOrigin) -> Unit,
) {
    val experience=rememberBotExperience()
    val feedback=rememberBotInteractionFeedback(experience)
    var tapPose by remember{mutableStateOf<MascotPose?>(null)}
    var tapStamp by remember{mutableIntStateOf(0)}
    var showLocalNotice by remember{mutableStateOf(false)}
    LaunchedEffect(experience.visible,experience.showNotices){if(!experience.visible||!experience.showNotices)showLocalNotice=false}
    LaunchedEffect(tapStamp){if(tapPose!=null){kotlinx.coroutines.delay(1100);tapPose=null}}
    BoxWithConstraints(modifier = modifier) {
        val recentActivity = rememberUserBotActivity(activity, activityStamp)
        val face = userBotExpression(activeAi, recentActivity)
        val density = LocalDensity.current
        var moved by remember { mutableStateOf(preferences.contains(KEY_X)) }
        val docked = !moved && homeMark != null
        if (docked && (homeMark == null || homeMark.height < with(density) { 40.dp.toPx() })) return@BoxWithConstraints
        val buttonSize = 54.dp
        val maxX = (maxWidth - buttonSize).coerceAtLeast(0.dp).value
        val maxY = (maxHeight - buttonSize).coerceAtLeast(0.dp).value
        val defaultX = (maxX - 14.dp.value).coerceAtLeast(8.dp.value)
        // Keep the default position above the app's bottom navigation and Android gesture area.
        val defaultY = (maxY - 116.dp.value).coerceAtLeast(8.dp.value)

        var savedX by remember {
            mutableStateOf(
                if (preferences.contains(KEY_X)) preferences.getFloat(KEY_X, defaultX).takeIf { it.isFinite() } ?: defaultX else defaultX,
            )
        }
        var savedY by remember {
            mutableStateOf(
                if (preferences.contains(KEY_Y)) preferences.getFloat(KEY_Y, defaultY).takeIf { it.isFinite() } ?: defaultY else defaultY,
            )
        }
        val x = (if (docked) homeMark!!.left / density.density else savedX).coerceIn(0f, maxX)
        val y = (if (docked) homeMark!!.top / density.density else savedY).coerceIn(0f, maxY)
        fun persistPosition() {
            preferences.edit().putFloat(KEY_X,savedX).putFloat(KEY_Y,savedY).apply()
        }
        fun moveTo(x: Float, y: Float): Boolean {
            moved = true
            savedX = x.coerceIn(0f,maxX)
            savedY = y.coerceIn(0f,maxY)
            persistPosition()
            return true
        }
        val anchorX by androidx.compose.runtime.rememberUpdatedState(x)
        val anchorY by androidx.compose.runtime.rememberUpdatedState(y)

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        with(density) { x.dp.roundToPx() },
                        with(density) { y.dp.roundToPx() },
                    )
                }
                .size(buttonSize)
                .pointerInput(maxWidth, maxHeight) {
                    var previous: Triple<Boolean,Float,Float>? = null
                    detectDragGesturesAfterLongPress(
                        onDragStart = { previous = Triple(moved,savedX,savedY) },
                        onDragEnd = { if (moved) persistPosition(); previous = null },
                        onDragCancel = { previous?.let { (oldMoved,oldX,oldY) ->
                            moved = oldMoved; savedX = oldX; savedY = oldY
                        }; previous = null },
                    ) { change, dragAmount ->
                        change.consume()
                        if (!moved) {
                            savedX = anchorX
                            savedY = anchorY
                            moved = true
                        }
                        val dx = with(density) { dragAmount.x.toDp().value }
                        val dy = with(density) { dragAmount.y.toDp().value }
                        savedX = (savedX + dx).coerceIn(0f, maxX)
                        savedY = (savedY + dy).coerceIn(0f, maxY)
                    }
                }
                .combinedClickable(onClick = {
                    feedback(false)
                    val width = maxWidth.value.coerceAtLeast(1f)
                    val height = maxHeight.value.coerceAtLeast(1f)
                    onOpenChat(
                        TransformOrigin(
                            pivotFractionX = ((x + buttonSize.value / 2f) / width).coerceIn(0f, 1f),
                            pivotFractionY = ((y + buttonSize.value / 2f) / height).coerceIn(0f, 1f),
                        ),
                    )
                }, onDoubleClick = if(experience.visible) ({feedback(true);tapPose=MascotPose.TapWake;tapStamp++;if(experience.showNotices)showLocalNotice=true}) else null)
                .semantics {
                    contentDescription = "Open AstraCode AI assistant"
                    customActions = listOf(
                        CustomAccessibilityAction("Move AstraBot to top left") { moveTo(8f,8f) },
                        CustomAccessibilityAction("Move AstraBot to bottom right") { moveTo(defaultX,defaultY) },
                        CustomAccessibilityAction("Reset AstraBot position") {
                            preferences.edit().remove(KEY_X).remove(KEY_Y).apply()
                            savedX = defaultX; savedY = defaultY; moved = false
                            true
                        },
                    ) + (if(experience.visible && experience.showNotices)listOf(CustomAccessibilityAction("Show local robot status"){showLocalNotice=true;true}) else emptyList())
                }
                .testTag("ai-floating-button"),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = CircleShape,
                color = if (docked) androidx.compose.ui.graphics.Color(0xFF322150)
                    else androidx.compose.ui.graphics.Color(0xFF8C43E5),
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shadowElevation = 12.dp,
                tonalElevation = 5.dp,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if(experience.visible)AstraBot(face, Modifier.size(42.dp), announce = false, idle = idleGestures, idleSequence = idleSequence,
                        accentColor = accentColor,accessory = accessory,
                        pose=actualPose?:tapPose.takeIf{activeAi==null && recentActivity==UserBotActivity.Idle})
                    else Text("AI")
                }
            }
            BotLocalNoticeMenu(showLocalNotice && experience.visible && experience.showNotices,{showLocalNotice=false},activity,noticeRows,onOpenNotice)
        }
    }
}

private const val KEY_X = "ai_floating_button_x_dp"
private const val KEY_Y = "ai_floating_button_y_dp"
