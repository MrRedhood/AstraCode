package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.MessageActivity

/** Local, presentation-only poses. None of these grants permissions or starts work. */
internal enum class MascotPose(val label: String) {
    Glow("Happy glow"), Sparkles("Excited sparkles"), HeadTilt("Thoughtful head tilt"),
    Curious("Curious scan"), Question("Perplexed questions"), Focus("Focused eyes"),
    Surprise("Surprised"), Blush("Shy blush"), Sleepy("Sleepy"), Wink("Playful wink"),
    Proud("Proud"), Worried("Worried"), Tears("Sad little tears"), HeartEyes("Heart eyes"),
    Relaxed("Relaxed"), Determined("Determined"),
    Blink("Idle blink"), Yawn("Yawn"), Sleep("Sleep"), Dream("Dream bubbles"),
    Float("Gentle float"), Bounce("Bounce"), Wave("Wave"), Dance("Celebration dance"),
    Spin("Celebration spin"), LookAround("Look around"), Hologram("Hologram"),
    Stretch("Stretch and wake"), Kiss("Blown kiss"), HeartsStars("Hearts and stars"),
    Peek("Peekaboo"), Recharge("Recharge"),
    Browse("Browse project files"), Edit("Edit a file"), Search("Search"), Think("Thinking"),
    Idea("Solution found"), Terminal("Terminal"), Team("Agent work"), Build("Building"),
    Debug("Debugging"), Error("Error"), Success("Verified success"), TapWake("Tap wake"),
}

internal val mascotIdlePoses = listOf(
    MascotPose.LookAround, MascotPose.Float, MascotPose.Yawn, MascotPose.Sleepy,
    MascotPose.Sleep, MascotPose.Dream, MascotPose.Recharge, MascotPose.Stretch,
    MascotPose.Peek, MascotPose.Wave,
)

internal fun mascotPoseFor(expression: Expression): MascotPose = when (expression) {
    Expression.Blink -> MascotPose.Blink
    Expression.Thinking -> MascotPose.Think
    Expression.Confused -> MascotPose.Error
    Expression.Idea -> MascotPose.Idea
    Expression.Reading -> MascotPose.Browse
    Expression.Scanning -> MascotPose.Search
    Expression.Coding -> MascotPose.Edit
    Expression.Terminal -> MascotPose.Terminal
    Expression.Skill -> MascotPose.Hologram
    Expression.Building -> MascotPose.Build
    Expression.Waiting -> MascotPose.Worried
    Expression.Speaking -> MascotPose.Focus
    Expression.Happy -> MascotPose.Success
    Expression.Waving -> MascotPose.Wave
    Expression.Team -> MascotPose.Team
}

internal fun verifiedCelebration(confirmed: Boolean, ordinal: Int): MascotPose =
    if (!confirmed) MascotPose.Blink else listOf(
        MascotPose.Success, MascotPose.Glow, MascotPose.Proud, MascotPose.Dance, MascotPose.Spin,
    )[Math.floorMod(ordinal, 5)]

internal fun mascotFaceForPose(pose: MascotPose): Expression = when (pose) {
    MascotPose.Glow, MascotPose.Proud, MascotPose.Dance, MascotPose.Spin, MascotPose.Success -> Expression.Happy
    MascotPose.Question, MascotPose.Error, MascotPose.Tears -> Expression.Confused
    MascotPose.HeadTilt, MascotPose.Think -> Expression.Thinking
    MascotPose.Curious, MascotPose.LookAround, MascotPose.Search -> Expression.Scanning
    MascotPose.Focus, MascotPose.Determined, MascotPose.Edit, MascotPose.Debug -> Expression.Coding
    MascotPose.Browse -> Expression.Reading
    MascotPose.Idea -> Expression.Idea
    MascotPose.Terminal -> Expression.Terminal
    MascotPose.Team -> Expression.Team
    MascotPose.Build -> Expression.Building
    MascotPose.Worried -> Expression.Waiting
    MascotPose.Hologram -> Expression.Skill
    MascotPose.Wave, MascotPose.TapWake -> Expression.Waving
    else -> Expression.Blink
}

/** A completed message or status caption alone is not evidence that work succeeded. */
internal fun hasVerifiedMascotOutcome(actions: List<MessageActivity>): Boolean =
    actions.none { !it.succeeded } && actions.any { it.kind in setOf(
        ActivityKind.COMMAND, ActivityKind.CREATED, ActivityKind.EDITED, ActivityKind.MOVED, ActivityKind.REMOVED,
    ) }

internal val RobotVisualPoseKey=androidx.compose.ui.semantics.SemanticsPropertyKey<String>("AstraBotVisualPose")
