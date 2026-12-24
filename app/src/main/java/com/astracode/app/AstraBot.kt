package com.astracode.app

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import com.astracode.connectors.MessageActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*
import kotlin.random.Random

internal enum class Expression {
    Blink, Thinking, Confused, Idea, Reading, Scanning, Coding, Terminal, Skill,
    Building, Waiting, Speaking, Happy, Waving, Team
}

internal fun expression(status: String, streaming: Boolean, code: Boolean, review: Boolean): Expression {
    if (review) return Expression.Waiting
    if (code) return Expression.Coding
    if (streaming) return Expression.Speaking
    val s = status.lowercase()
    return when {
        listOf("failed","error","corrected","declined","interrupted").any { it in s } -> Expression.Confused
        "skill" in s -> Expression.Skill
        "gradle" in s || "build" in s || "install" in s -> Expression.Building
        "command" in s || "terminal" in s || "javascript" in s -> Expression.Terminal
        "search" in s || "find " in s || "inspect" in s || "list files" in s -> Expression.Scanning
        "assign" in s || "agent" in s || "comparing" in s -> Expression.Team
        "reading result" in s || "plan" in s -> Expression.Idea
        "read" in s || "preparing " in s && "request" !in s -> Expression.Reading
        "file" in s || "edit" in s || "writing" in s -> Expression.Coding
        "waiting" in s || "review" in s -> Expression.Waiting
        else -> Expression.Thinking
    }
}

internal enum class UserBotActivity { Idle, Browse, Edit, Chat, Terminal, Search }

internal fun userBotExpression(activeAi: Expression?, activity: UserBotActivity): Expression =
    activeAi ?: when (activity) {
        UserBotActivity.Browse -> Expression.Scanning
        UserBotActivity.Edit -> Expression.Coding
        UserBotActivity.Chat -> Expression.Reading
        UserBotActivity.Terminal -> Expression.Terminal
        UserBotActivity.Search -> Expression.Scanning
        UserBotActivity.Idle -> Expression.Blink
    }

internal enum class TerminalBotOutcome(val label:String){
    ExitOk("Command exited 0"), ExitError("Command exited with error"), Timeout("Command timed out"),
    Unavailable("Terminal unavailable"), ExecutionError("Command could not run"), DirectoryChanged("Directory changed"), DirectoryRejected("Directory unavailable")
}
internal data class TerminalBotReceipt(val outcome:TerminalBotOutcome,val time:Long)
internal fun terminalBotExpression(reviewing:Boolean,busy:Boolean,activity:UserBotActivity,outcome:TerminalBotOutcome?):Expression=when{
    reviewing->Expression.Waiting
    busy->Expression.Terminal
    outcome in setOf(TerminalBotOutcome.ExitError,TerminalBotOutcome.Timeout,TerminalBotOutcome.Unavailable,TerminalBotOutcome.ExecutionError,TerminalBotOutcome.DirectoryRejected)->Expression.Confused
    outcome==TerminalBotOutcome.ExitOk||outcome==TerminalBotOutcome.DirectoryChanged->Expression.Waving
    else->userBotExpression(null,activity)
}
@Composable internal fun rememberTerminalBotOutcome(receipt:TerminalBotReceipt?):TerminalBotOutcome?{
    var visible by remember{mutableStateOf<TerminalBotOutcome?>(null)}
    LaunchedEffect(receipt){
        val age=receipt?.let{android.os.SystemClock.elapsedRealtime()-it.time} ?:Long.MAX_VALUE
        visible=receipt?.outcome?.takeIf{age in 0..3200}
        if(visible!=null){kotlinx.coroutines.delay((3200-age).coerceAtLeast(1));visible=null}
    }
    return visible
}

@Composable
internal fun rememberUserBotActivity(activity: UserBotActivity, stamp: Any?): UserBotActivity {
    var current by remember { mutableStateOf(UserBotActivity.Idle) }
    LaunchedEffect(activity, stamp) {
        current = activity
        if (activity != UserBotActivity.Idle) {
            kotlinx.coroutines.delay(3_200)
            current = UserBotActivity.Idle
        }
    }
    return current
}

internal enum class Motion {
    Orbit, Ripple, Wave, Pulse, Chase, Equalizer, Helix, Radar, Diamond, Spinner,
    Bounce, Comet, Tunnel, Rain, Pendulum
}

internal class MotionDeck(private val random: Random = Random.Default) {
    private val bag = mutableListOf<Motion>()
    private var last: Motion? = null
    fun draw(): Motion {
        if (bag.isEmpty()) {
            bag.addAll(Motion.entries.shuffled(random))
            if (bag.last() == last) bag.add(0,bag.removeAt(bag.lastIndex))
        }
        return bag.removeAt(bag.lastIndex).also { last = it }
    }
}

internal enum class RobotAccent(val label: String, val color: Color) {
    Mint("Mint", Color(0xFF7FFFE6)),
    Sky("Sky", Color(0xFF83C8FF)),
    Orchid("Orchid", Color(0xFFD4AFFF)),
    Peach("Peach", Color(0xFFFFBF99));

    companion object {
        fun read(name: String?) = entries.firstOrNull { it.name == name } ?: Mint
    }
}

private val ice = Color(0xFF7FFFE6)
private val violet = Color(0xFFA391FF)
internal enum class RobotAccessory(val label: String) {
    None("No accessory"), Headphones("Headphones"), Bow("Tiny bow"), Glasses("Round glasses"), Antenna("Star antenna"), Helmet("Mini helmet");

    companion object {
        fun read(name: String?) = entries.firstOrNull { it.name == name } ?: None
    }
}

private val shell = Color(0xFFECEBFF)
private val night = Color(0xFF10132D)
private val screen = Color(0xFF203354)

@Composable
private fun clock(active: Boolean, duration: Int): State<Float> {
    if (!active || !ValueAnimator.areAnimatorsEnabled() || !LocalAstraMotionAllowed.current) return remember { mutableFloatStateOf(.18f) }
    return rememberInfiniteTransition(label="AstraBot").animateFloat(
        0f,1f,infiniteRepeatable(tween(duration,easing=LinearEasing)),label="cycle")
}

@Composable
internal fun AstraBot(
    face: Expression,
    modifier: Modifier,
    active: Boolean = true,
    accentColor: Color = ice,
    announce: Boolean = true,
    pose: MascotPose? = null,
    idle: Boolean = false,
    idleSequence: List<IdlePoseBeat> = defaultIdlePoseSequence,
    accessory: RobotAccessory = RobotAccessory.None,
    taskProgress: RobotProgress? = null,
    externalGaze: Offset?=null,
) {
    val experience=rememberBotExperience()
    if(!experience.visible)return
    val device=rememberBotDeviceCondition(active && (experience.adaptive || idle))
    val motionEnabled=botMotionAllowed(experience,device,ValueAnimator.areAnimatorsEnabled()&&LocalAstraMotionAllowed.current)
    var idlePose by remember{mutableStateOf(MascotPose.Blink)}
    var touchEpoch by remember{mutableIntStateOf(0)}
    var look by remember { mutableStateOf<Offset?>(null) }
    val themeAccent=if(experience.followTheme) MaterialTheme.colorScheme.primary else accentColor
    LaunchedEffect(idle,active,face,motionEnabled,idleSequence,experience.sleep,experience.randomIdle,experience.personality,touchEpoch) {
        idlePose=MascotPose.Blink
        if(idle && active && face==Expression.Blink && touchEpoch>0){
            if(motionEnabled){idlePose=MascotPose.TapWake;kotlinx.coroutines.delay(900);idlePose=MascotPose.Blink}
        }
        if(idle && face==Expression.Blink && active && !motionEnabled && experience.sleep){
            kotlinx.coroutines.delay(60000);idlePose=MascotPose.Sleep
        } else if(idle && face==Expression.Blink && motionEnabled && active) {
            var elapsed=0L
            val interval=experience.personality.idleIntervalMs
            var next=0
            var order=if(experience.randomIdle)idleSequence.shuffled() else idleSequence
            while(true){
                val wait=if(experience.sleep)(60_000L-elapsed).coerceIn(1,interval) else interval
                kotlinx.coroutines.delay(wait)
                elapsed+=wait
                if(experience.sleep && elapsed>=60_000L){
                    idlePose=MascotPose.Sleep
                    break
                }
                if(order.isNotEmpty()){
                    val beat=order[next]
                    idlePose=beat.pose
                    next++
                    if(next>=order.size){next=0;if(experience.randomIdle)order=idleSequence.shuffled()}
                    val hold=if(experience.sleep)beat.milliseconds.toLong().coerceAtMost(60_000L-elapsed) else beat.milliseconds.toLong()
                    kotlinx.coroutines.delay(hold)
                    elapsed+=hold
                    idlePose=MascotPose.Blink
                    if(experience.sleep && elapsed>=60_000L){idlePose=MascotPose.Sleep;break}
                }
            }
        }
    }
    var gesturePose by remember{mutableStateOf<MascotPose?>(null)}
    var gestureStamp by remember{mutableIntStateOf(0)}
    LaunchedEffect(gestureStamp){if(gesturePose!=null){kotlinx.coroutines.delay(1200);gesturePose=null}}
    val activeGaze=if(experience.touchTracking)look ?: externalGaze else null
    val chosen=pose ?: if(idle && face==Expression.Blink) {gesturePose ?: if(idlePose==MascotPose.Blink)idleEnvironmentPose(device)?:idlePose else idlePose} else mascotPoseFor(face)
    val renderFace=pose?.let(::mascotFaceForPose) ?: (if(chosen==MascotPose.Ready)Expression.Waving else face)
    val time=clock(active && motionEnabled,experience.personality.animationPeriod)
    val trackedModifier=modifier.pointerInput(experience.touchTracking,experience.swipeGestures,idle) {
    awaitPointerEventScope {
        var wasPressed=false
        var start:Offset?=null
        var startTime=0L
        var last:Offset?=null
        val minimum=maxOf(12.dp.toPx(), minOf(size.width,size.height)*.27f)
        while(true){
            val event=awaitPointerEvent(PointerEventPass.Initial)
            val touch=event.changes.firstOrNull{it.pressed}
            val pressed=touch!=null
            if(pressed&&!wasPressed){start=touch?.position;last=start;startTime=touch?.uptimeMillis?:0L}
            if(pressed)last=touch?.position
            if(event.changes.count{it.pressed}>1)start=null
            if(!pressed&&wasPressed){
                val initial=start;val end=event.changes.firstOrNull()?.position ?:last
                if(idle&&experience.swipeGestures&&initial!=null&&end!=null){
                    val duration=(event.changes.firstOrNull()?.uptimeMillis?:startTime)-startTime
                    robotSwipePose(end.x-initial.x,end.y-initial.y,minimum,duration)?.let{
                        gesturePose=it;gestureStamp++
                    }
                }
                start=null;last=null
            }
            if(idle&&pressed!=wasPressed)touchEpoch++
            wasPressed=pressed
            look=if(experience.touchTracking)touch?.let{
               Offset((it.position.x/size.width.coerceAtLeast(1)*2-1).coerceIn(-1f,1f),
                   (it.position.y/size.height.coerceAtLeast(1)*2-1).coerceIn(-1f,1f))
            }else null
        }
    }
}

    Canvas(trackedModifier.semantics {
        this[RobotVisualPoseKey]=chosen.name
        this[RobotGazeKey]=robotGazeDirection(activeGaze)
        if(announce) contentDescription="AstraBot, ${face.name}" + (if(chosen in setOf(MascotPose.Overheated,MascotPose.LowBattery,MascotPose.Offline))"; "+chosen.label else "") + (taskProgress?.let{"; ${it.completed} of ${it.total} proposals validated"} ?: "")
    }) {
        val f = time.value
        val a = f * 2f * PI.toFloat()
        val beat = sin(a*2)
        val blink = ((abs(f-.90f)-.006f)*45f).coerceIn(.06f,1f)
        val jump = when (chosen) {
            MascotPose.Bounce, MascotPose.TapWake, MascotPose.Dance, MascotPose.Sparkles -> -9f * abs(beat)
            MascotPose.Float, MascotPose.Hologram -> -4f + 3f * sin(a)
            MascotPose.Sleep, MascotPose.Dream, MascotPose.Recharge -> 2.5f + sin(a)
            MascotPose.Stretch -> -4f * abs(sin(a))
            MascotPose.Peek -> 9f * (1f + sin(a))
            MascotPose.Success -> -7f * abs(beat)
            else -> 2f * beat
        }
        val turn = when {
            chosen == MascotPose.HeadTilt -> -10f + 7f * sin(a)
            chosen == MascotPose.Dance -> 11f * beat
            chosen == MascotPose.Relaxed -> -6f
            else -> when(renderFace) {
            Expression.Confused -> 11f + beat * 5
            Expression.Thinking -> -7f + sin(a)*4
            Expression.Waving -> -5f
            Expression.Team -> sin(a)*9
            else -> 0f
            }
        }
        val accent = when (renderFace) {
            Expression.Idea, Expression.Waiting -> Color(0xFFFFD677)
            Expression.Confused -> Color(0xFFFF7979)
            Expression.Skill -> Color(0xFFE4ABFF)
            else -> themeAccent
        }
        fun point(x:Float,y:Float) = Offset(x,y)
        fun stroke(x:Float,y:Float,u:Float,v:Float,w:Float=3f,c:Color=accent) =
            drawLine(c,point(x,y),point(u,v),w,StrokeCap.Round)
        fun pill(x:Float,y:Float,w:Float,h:Float,r:Float,c:Color) =
            drawRoundRect(c,point(x,y),Size(w,h),CornerRadius(r))
        fun star(x:Float,y:Float,r:Float,c:Color) {
            val path = Path()
            for (i in 0..7) {
                val d = if (i%2==0) r else r*.35f
                val px=x+cos(i*PI/4).toFloat()*d
                val py=y+sin(i*PI/4).toFloat()*d
                if (i==0) path.moveTo(px,py) else path.lineTo(px,py)
            }
            path.close()
            drawPath(path,c)
        }
        fun heart(x: Float, y: Float, r: Float, color: Color) {
            val shape = Path().apply {
                moveTo(x, y+r)
                cubicTo(x-2f*r, y-r*.35f, x-r, y-1.45f*r, x, y-r*.32f)
                cubicTo(x+r, y-1.45f*r, x+2f*r, y-r*.35f, x, y+r)
                close()
            }
            drawPath(shape,color)
        }
        fun ring(x: Float, y: Float, radius: Float, color: Color, width: Float = 2f) =
            drawCircle(color, radius, point(x,y), style = Stroke(width))
        val rose = Color(0xFFFF8EB4)
        scale(size.minDimension/100f,pivot=Offset.Zero) {
            if (chosen in setOf(MascotPose.Glow, MascotPose.Proud, MascotPose.Success, MascotPose.Hologram)) {
                val color = if (chosen == MascotPose.Hologram) violet else accent
                drawCircle(color.copy(alpha = .16f), 38f+4f*sin(a), point(50f,48f))
                ring(50f,48f,42f+3f*beat,color.copy(alpha=.30f))
            }
            drawOval(violet.copy(.24f),point(27f+beat*3,94f),Size(46f-beat*6,5f))
            rotate(if (chosen == MascotPose.Spin) 360f * f else 0f, pivot = point(50f,51f)) {
            translate(0f,jump) {
                pill(32f,66f,36f,25f,13f,violet)
                pill(33f,64f,34f,24f,12f,shell)
                pill(41f,73f,18f,12f,5f,night)
                star(50f,79f,5f,accent)
                rotate(turn,point(50f,46f)) {
                    stroke(50f,23f,50f,12f,4f,violet)
                    drawCircle(accent.copy(.2f),8f+beat*2,point(50f,12f))
                    if (renderFace == Expression.Idea || renderFace == Expression.Skill) star(50f,12f,9f+beat*2,accent)
                    else drawCircle(accent,4.5f,point(50f,12f))
                    pill(4f,36f,92f,23f,9f,violet)
                    pill(5f,40f,90f,13f,6f,accent)
                    drawRoundRect(Brush.verticalGradient(listOf(Color.White,shell,Color(0xFF9389E7)),18f,73f),
                        point(10f,18f),Size(80f,55f),CornerRadius(24f))
                    pill(16f,26f,68f,40f,18f,night)
                    pill(19f,28f,62f,34f,16f,screen)
                    pill(20f,32f,60f,30f,14f,night)
                    when (accessory) {
                        RobotAccessory.None, RobotAccessory.Glasses -> Unit
                        RobotAccessory.Antenna -> {star(50f,10f,8f,themeAccent);ring(50f,12f,11f,violet,2f)}
                        RobotAccessory.Helmet -> {drawArc(violet,180f,180f,false,point(6f,13f),Size(88f,62f),style=Stroke(5f));pill(16f,24f,68f,5f,2f,themeAccent)}
                        RobotAccessory.Headphones -> {
                            drawArc(violet,190f,160f,false,point(10f,5f),Size(80f,57f),style = Stroke(4f,cap = StrokeCap.Round))
                            pill(4f,35f,8f,22f,4f,accentColor)
                            pill(88f,35f,8f,22f,4f,accentColor)
                        }
                        RobotAccessory.Bow -> {
                            val bow = Path().apply {
                                moveTo(42f,22f); lineTo(31f,15f); lineTo(31f,29f); close()
                                moveTo(42f,22f); lineTo(53f,15f); lineTo(53f,29f); close()
                            }
                            drawPath(bow,rose)
                            drawCircle(violet,3.5f,point(42f,22f))
                        }
                    }

                    val dx = when {
                        chosen in setOf(MascotPose.LookAround, MascotPose.Curious, MascotPose.Search) -> sin(a * 2) * 7
                        chosen == MascotPose.Blush -> -4f
                        else -> when(renderFace) {
                        Expression.Scanning -> sin(a*2)*7
                        Expression.Reading -> (f*4%1f)*10-5
                        Expression.Thinking -> -4f
                        Expression.Waiting -> 5*sin(a)
                        else -> 0f
                        }
                    }
                    for (sign in listOf(-1,1)) {
                        val x=50f+sign*14+dx+(if(experience.touchTracking)activeGaze?.x?.times(4f) ?:0f else 0f)
                        val y=when(renderFace) {
                            Expression.Thinking -> 40f
                            Expression.Reading -> 47f
                            Expression.Confused -> 44f+sign*3
                            else -> 44f
                        }+(if(experience.touchTracking)activeGaze?.y?.times(3f) ?:0f else 0f)
                        val h=blink*(if (renderFace==Expression.Confused) 12f-sign*5 else 15f)
                        when (chosen) {
                            MascotPose.HeartEyes -> heart(x, y, 7f, rose)
                            MascotPose.Sleep, MascotPose.Sleepy, MascotPose.Dream, MascotPose.Recharge,
                            MascotPose.Relaxed, MascotPose.Yawn -> stroke(x-5f,y,x+5f,y,3f)
                            MascotPose.Wink -> if (sign==1 && f < .66f) stroke(x-5f,y,x+5f,y,3f)
                                else pill(x-4f,y-h/2,8f,h,4f,accent)
                            MascotPose.Surprise -> {
                                ring(x,y,7f,accent,3f)
                                drawCircle(accent,2f,point(x,y))
                            }
                            MascotPose.Focus, MascotPose.Determined, MascotPose.Debug -> {
                                pill(x-5f,y-4f,10f,8f,3f,accent)
                                stroke(x-5f,y-8f-sign*2f,x+5f,y-8f+sign*2f,2f,accent)
                            }
                            MascotPose.Worried, MascotPose.Tears -> {
                                stroke(x-5f,y-9f+sign*3f,x+5f,y-9f-sign*3f,2f,accent)
                                pill(x-4f,y-h/2,8f,h,4f,accent)
                                if (chosen == MascotPose.Tears) {
                                    drawOval(ice.copy(alpha=.8f),point(x-1f,y+7f+(f*.9f%1)*7f),Size(3f,5f))
                                }
                            }
                            MascotPose.Glow, MascotPose.Proud, MascotPose.Sparkles, MascotPose.Dance,
                            MascotPose.Spin -> drawArc(accent,190f,160f,false,point(x-6,y-4),Size(12f,14f),style=Stroke(4f,cap=StrokeCap.Round))
                            else -> when(renderFace) {
                            Expression.Happy, Expression.Waving -> drawArc(accent,190f,160f,false,point(x-6,y-4),Size(12f,14f),style=Stroke(4f,cap=StrokeCap.Round))
                            Expression.Skill, Expression.Idea -> star(x,y,8f+beat*2,accent)
                            Expression.Terminal, Expression.Coding -> {
                                val dir=if(renderFace==Expression.Terminal) 1 else sign
                                stroke(x-4*dir,y-6,x+3*dir,y,3.5f)
                                stroke(x+3*dir,y,x-4*dir,y+6,3.5f)
                            }
                            else -> {
                                pill(x-4.5f,y-h/2,9f,h,5f,accent)
                                if(h>7) drawCircle(Color.White,1.8f,point(x-1,y-h/2+3))
                            }
                        }
                        }
                        val cheeks = if (chosen == MascotPose.Blush || chosen == MascotPose.Kiss) 9f else 6f
                        pill(47f+sign*22,53f,cheeks,3f,2f,rose)
                    }
                    when {
                        chosen == MascotPose.Yawn || chosen == MascotPose.Surprise ->
                            drawOval(accent,point(46f,51f),Size(8f,4f+4f*abs(beat)))
                        chosen == MascotPose.Kiss ->
                            drawOval(rose,point(47f,52f),Size(6f,5f))
                        chosen in setOf(MascotPose.Sleep,MascotPose.Dream,MascotPose.Recharge) ->
                            stroke(47f,55f,53f,55f,2f,accent)
                        else -> when(renderFace) {
                        Expression.Speaking -> pill(45f,51f,10f,5f+4*sin(6*a),5f,accent)
                        Expression.Terminal -> stroke(46f,55f,54f,55f,3f,accent.copy(.6f+.4f*beat))
                        Expression.Confused -> drawCircle(accent,3.5f,point(50f,55f),style=Stroke(2f))
                        Expression.Waiting -> repeat(3) { drawCircle(accent,1.7f+sin(a*2-it)*.7f,point(44f+6*it,55f)) }
                        else -> drawArc(accent,10f,160f,false,point(44f,48f),Size(12f,9f),style=Stroke(2.8f,cap=StrokeCap.Round))
                    }
                    }
                    if (accessory == RobotAccessory.Glasses) {
                        ring(36f,42f,10f,accentColor,2f)
                        ring(64f,42f,10f,accentColor,2f)
                        stroke(46f,42f,54f,42f,2f,accentColor)
                    }
                    if(renderFace==Expression.Scanning || chosen == MascotPose.Browse) stroke(24f,45f+12*beat,76f,45f+12*beat,2f,accent.copy(.5f))
                }
                for (side in listOf(-1,1)) {
                    val hand = when {
                        (renderFace == Expression.Waving || chosen == MascotPose.Wave) && side==1 -> point(88f+6*beat,66f+4*cos(a*2))
                        chosen == MascotPose.Stretch -> point(50f+side*(28f+10f*abs(beat)),64f-9f*abs(beat))
                        chosen == MascotPose.Peek -> point(50f+side*16f,54f-5f*beat)
                        chosen == MascotPose.Dance -> point(50f+side*36f,63f+side*8f*beat)
                        chosen == MascotPose.Kiss && side==1 -> point(58f+21f*f,58f-11f*f)
                        renderFace == Expression.Thinking && side== -1 -> point(33f,66f+beat)
                        renderFace == Expression.Happy -> point(50f+38*side,68f+3*beat)
                        renderFace in listOf(Expression.Coding,Expression.Terminal,Expression.Building) -> point(50f+22*side,80f+side*5*sin(a*5))
                        else -> point(50f+28*side,77f+side*beat*2)
                    }
                    drawCircle(violet,8f,hand)
                    drawCircle(shell,7f,hand-point(0f,2f))
                }
                when (chosen) {
                    MascotPose.Sparkles, MascotPose.HeartsStars, MascotPose.Glow, MascotPose.Dance -> {
                        star(12f,19f,3f+2f*abs(beat),accent)
                        star(87f,15f,4f+2f*abs(sin(a)),accent)
                        if (chosen == MascotPose.HeartsStars) heart(80f,70f-12f*f,5f,rose)
                    }
                    MascotPose.Kiss -> heart(72f+16f*f,49f-20f*f,4f+2f*beat,rose)
                    MascotPose.Question, MascotPose.Error, MascotPose.Think -> {
                        drawArc(accent,180f,260f,false,point(80f,10f),Size(10f,10f),style=Stroke(2f))
                        stroke(85f,19f,85f,23f,2f)
                        drawCircle(accent,1.3f,point(85f,27f))
                    }
                    MascotPose.Curious, MascotPose.Search -> {
                        ring(84f,60f,8f,accent)
                        stroke(90f,66f,96f,72f,3f)
                    }
                    MascotPose.Dream, MascotPose.Sleep -> {
                        drawCircle(ice.copy(alpha=.40f),3f,point(76f,20f-4f*beat))
                        drawCircle(ice.copy(alpha=.62f),5f,point(84f,14f-4f*beat))
                        if (chosen == MascotPose.Dream) ring(91f,7f,5f,ice.copy(alpha=.70f))
                        stroke(72f,9f,78f,9f,1.5f);stroke(78f,9f,72f,14f,1.5f);stroke(72f,14f,78f,14f,1.5f)
                        stroke(84f,2f,92f,2f,1.5f);stroke(92f,2f,84f,8f,1.5f);stroke(84f,8f,92f,8f,1.5f)
                    }
                    MascotPose.Recharge -> {
                        pill(68f,79f,25f,9f,2f,screen)
                        pill(92f,82f,3f,3f,1f,ice)
                        pill(70f,81f,6f+14f*f,5f,1f,ice)
                    }
                    MascotPose.Hologram, MascotPose.Edit, MascotPose.Terminal -> {
                        val panelColor = if (chosen == MascotPose.Hologram) violet else accent
                        pill(66f,66f,29f,20f,3f,screen.copy(alpha=.85f))
                        for (row in 0..2) stroke(70f,71f+row*4f,84f+row*2f,71f+row*4f,1.8f,panelColor.copy(alpha=.72f))
                        pill(88f,79f,3f,2f,1f,panelColor.copy(alpha=.4f+.5f*abs(beat)))
                    }
                    MascotPose.Team -> {
                        stroke(16f,78f,31f,78f,2f,violet)
                        drawCircle(violet,4f,point(17f,78f))
                        drawCircle(accent,3f,point(18f+11f*f,78f))
                        drawCircle(ice,4f,point(30f,78f))
                    }
                    MascotPose.Build -> {
                        val assemble = 7f * (1f-f)
                        pill(74f,74f,15f,10f,3f,ice)
                        pill(74f,67f-assemble,15f,6f,3f,accent)
                        stroke(77f,67f-assemble,75f,64f-assemble,1.3f)
                        stroke(86f,67f-assemble,88f,64f-assemble,1.3f)
                        drawCircle(night,1f,point(78f,70f-assemble))
                        drawCircle(night,1f,point(85f,70f-assemble))
                    }
                    MascotPose.Idea -> {
                        drawCircle(accent.copy(alpha=.28f),7f+2f*beat,point(85f,16f))
                        drawCircle(accent,4.5f,point(85f,16f))
                        stroke(83f,21f,87f,21f,2f)
                        stroke(84f,24f,86f,24f,2f)
                    }
                    MascotPose.Debug -> {
                        ring(79f,77f,5f,accent,3f)
                        for (spoke in 0..5) {
                            val angle = spoke*PI.toFloat()/3f+a
                            stroke(79f+5f*cos(angle),77f+5f*sin(angle),79f+8f*cos(angle),77f+8f*sin(angle),2f)
                        }
                    }
                    MascotPose.Repairing -> {
                        ring(79f,72f,5f,accent,3f)
                        stroke(76f,76f,67f,87f,5f)
                        stroke(80f,67f,85f,64f,2.5f)
                    }
                    MascotPose.Testing -> {
                        pill(70f,64f,24f,23f,4f,screen)
                        for(row in 0..2){
                           ring(76f,70f+row*6f,2f,accent,1f)
                           stroke(80f,70f+row*6f,90f,70f+row*6f,1.7f)
                        }
                    }
                    MascotPose.Warning, MascotPose.Overheated, MascotPose.LowBattery -> {
                        val amber=Color(0xFFFFBE66)
                        when(chosen){
                            MascotPose.Overheated -> {
                                ring(80f,78f,10f,amber,2f)
                                for(i in 0..3){val angle=i*PI.toFloat()/2+a;stroke(80f,78f,80f+8f*cos(angle),78f+8f*sin(angle),3f,amber)}
                            }
                            MascotPose.LowBattery -> {
                                pill(67f,75f,25f,11f,2f,screen)
                                pill(92f,78f,3f,5f,1f,amber)
                                pill(70f,78f,4f,5f,1f,amber)
                            }
                            else -> {
                                val warning=Path().apply{moveTo(81f,65f);lineTo(94f,88f);lineTo(68f,88f);close()}
                                drawPath(warning,amber,style=Stroke(2f))
                                stroke(81f,72f,81f,81f,2f,amber);drawCircle(amber,1.5f,point(81f,84f))
                            }
                        }
                    }
                    MascotPose.Offline -> {
                        stroke(73f,8f,90f,25f,3f,Color(0xFF9BA9BC));ring(82f,17f,8f,Color(0xFF9BA9BC),2f)
                    }
                    MascotPose.Reconnecting -> drawArc(accent,360f*f,230f,false,point(73f,7f),Size(18f,18f),style=Stroke(2f))
                    MascotPose.Saving -> {
                        pill(71f,67f,22f,20f,4f,screen)
                        pill(76f,69f,12f,5f,1f,accent)
                        pill(76f,79f,12f,6f,1f,accent.copy(alpha=.65f))
                    }
                    MascotPose.Reviewing -> {
                        pill(68f,64f,20f,23f,3f,screen)
                        repeat(3){stroke(72f,69f+it*4,84f,69f+it*4,1.5f,accent)}
                        ring(86f,78f,6f,accent,2f);stroke(90f,83f,95f,88f,2f)
                    }
                    MascotPose.Ready -> star(84f,21f,5f+2f*beat,accent)
                    MascotPose.Proud, MascotPose.TapWake -> star(84f,21f,5f+2f*beat,accent)
                    MascotPose.Spin -> ring(50f,66f,40f,accent.copy(alpha=.32f))
                    else -> Unit
                }
                when(renderFace) {
                    Expression.Thinking -> repeat(3) { drawCircle(ice,2.2f+sin(a*2-it),point(67f+9*it,13f)) }
                    Expression.Idea,Expression.Happy,Expression.Skill -> {
                        star(15f,19f,6f+beat*2,accent)
                        star(85f,17f,7f-beat*3,accent)
                    }
                    Expression.Building -> repeat(3){ drawCircle(ice.copy(alpha=(0.25f+0.65f*abs(sin(a-it))).coerceIn(0f,1f)),2.5f,point(43f+it*7,92f)) }
                    Expression.Confused -> {
                        drawArc(accent,190f,255f,false,point(78f,5f),Size(11f,11f),style=Stroke(3.5f,cap=StrokeCap.Round))
                        drawCircle(accent,2f,point(84f,21f))
                    }
                    else -> Unit
                }
            }
        }
    }
        taskProgress?.let { progress ->
            val d=size.minDimension
            if(d>0f) {
                val line=(d*.035f).coerceAtLeast(1f)
                val dim=(d-line*2).coerceAtLeast(0f)
                val top=Offset((size.width-dim)/2,(size.height-dim)/2)
                drawArc(themeAccent.copy(alpha=.25f),-90f,360f,false,top,Size(dim,dim),style=Stroke(line))
                if(progress.completed>0)drawArc(themeAccent,-90f,360f*progress.fraction,false,top,Size(dim,dim),style=Stroke(line,cap=StrokeCap.Round))
            }
        }

    }
}

@Composable
internal fun LiveAction(face: Expression, motion: Motion, status: String, model: String, last: MessageActivity?,
    accentColor: Color = ice, accessory: RobotAccessory = RobotAccessory.None) {
    val time = clock(true,1600)
    val activityPose = when {
        status.contains("List files", ignoreCase = true) -> MascotPose.Browse
        status.startsWith("Diagnosing", ignoreCase = true) || status.startsWith("Fixing", ignoreCase = true) -> MascotPose.Debug
        else -> null
    }
    Surface(Modifier.fillMaxWidth().padding(horizontal=9.dp,vertical=3.dp).testTag("live-activity"),
        color=Color(0xFF201F2B),shape=MaterialTheme.shapes.large) {
        Row(Modifier.padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            AstraBot(face,Modifier.size(48.dp), accentColor = accentColor, pose = activityPose, accessory = accessory)
            Column(Modifier.weight(1f)) {
                Text("AstraBot · $model",fontSize=12.sp,color=violet,maxLines=1,overflow=TextOverflow.Ellipsis)
                AstraMotionContent(status,label="Current action") { caption ->
                    Text(caption,fontSize=13.sp,lineHeight=17.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                if (last!=null) AstraMotionContent(last,label="Last completed action") { action ->
                    Text((if(action.succeeded) "✓ " else "! ")+action.kind.label+" · "+action.detail,
                        color=if(action.succeeded) ice else MaterialTheme.colorScheme.error,
                        fontSize=11.sp,lineHeight=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            Canvas(Modifier.size(34.dp)) {
                val f=time.value
                val a=f*2*PI.toFloat()
                scale(size.width/40,pivot=Offset.Zero) {
                    val origin=Offset(20f,20f)
                    fun polar(t:Float,r:Float)=origin+Offset(cos(t)*r,sin(t)*r)
                    fun dot(x:Float,y:Float,r:Float=2.3f,c:Color=ice)=drawCircle(c,r,Offset(x,y))
                    fun ring(r:Float,c:Color)=drawCircle(c,r,origin,style=Stroke(2f))
                    when(motion) {
                        Motion.Orbit -> {
                            ring(14f,screen)
                            drawCircle(ice,4f,polar(a,14f))
                            drawCircle(violet,3f,polar(-a*2,8f))
                        }
                        Motion.Ripple -> repeat(3) {
                            val p=(f+it/3f)%1f
                            ring(2+p*16,ice.copy(1-p))
                        }
                        Motion.Wave -> repeat(6) { dot(5f+it*6,20+8*sin(2*a-it)) }
                        Motion.Pulse -> {
                            ring(12f+4*sin(a),violet)
                            drawCircle(ice,6f-3*sin(a),origin)
                        }
                        Motion.Chase -> repeat(5) { dot(6f+it*7,20f,2.5f+sin(a-it),ice.copy(.55f+.44f*sin(a-it))) }
                        Motion.Equalizer -> repeat(6) {
                            val h=9+7*sin(2*a-it*2)
                            drawLine(if(it%2==0) ice else violet,Offset(5f+6*it,20-h),Offset(5f+6*it,20+h),3f,StrokeCap.Round)
                        }
                        Motion.Helix -> repeat(7) {
                            val h=8*sin(a+it*.8f)
                            dot(5f+it*5,20f+h,2f,violet)
                            dot(5f+it*5,20f-h,2f)
                        }
                        Motion.Radar -> {
                            ring(16f,violet)
                            ring(8f,screen)
                            drawLine(ice,origin,polar(a,16f),2f)
                            drawCircle(ice.copy(1-f),3f,polar(.2f,12f))
                        }
                        Motion.Diamond -> rotate(a*57.29578f,origin) {
                            repeat(4) { drawCircle(if(it%2==0) ice else violet,4f,polar(it*1.5708f,10+4*sin(2*a))) }
                        }
                        Motion.Spinner -> repeat(8) {
                            val t=it*.7854f
                            drawLine(ice.copy(.56f+.43f*cos(a-t)),polar(t,10f),polar(t,16f),3f,StrokeCap.Round)
                        }
                        Motion.Bounce -> repeat(3) { dot(9f+11*it,28-16*abs(sin(a-it*.65f)),4f) }
                        Motion.Comet -> repeat(16) { drawCircle(ice.copy(1-it/16f),4f-it*.2f,polar(a*2-it*.17f,14f)) }
                        Motion.Tunnel -> repeat(3) {
                            val p=(f+it/3f)%1f
                            val r=2+p*16
                            drawRect(violet.copy(1-p),origin-Offset(r,r),Size(2*r,2*r),style=Stroke(2f))
                        }
                        Motion.Rain -> repeat(5) {
                            val p=(2*f+it*.37f)%1f
                            dot(6f+it*7,5+30*p,2.7f,ice.copy(sin(p*PI.toFloat()).coerceIn(0f,1f)))
                        }
                        Motion.Pendulum -> {
                            val end=polar(1.57f+.95f*sin(a),16f)-Offset(0f,8f)
                            drawLine(violet,Offset(20f,12f),end,2f)
                            drawCircle(ice,4f,end)
                        }
                    }
                }
            }
        }
    }
}
