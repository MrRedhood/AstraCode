package com.astracode.app

import java.io.File
import kotlinx.coroutines.*

internal data class TapPoint(val x: Int,val y: Int)

internal fun visibleTarget(tree: String, pkg: String, label: String): TapPoint? {
    val nodes = Regex("""<node\s+[^>]*>""").findAll(tree)
    fun String.attr(name: String) = Regex("""\s$name="([^"]*)"""").find(this)?.groupValues?.get(1)
    return nodes.mapNotNull { item ->
        val xml = item.value
        if (xml.attr("package") != pkg || xml.attr("enabled") != "true" || xml.attr("password") == "true") return@mapNotNull null
        val names = listOfNotNull(xml.attr("text"),xml.attr("content-desc"),xml.attr("resource-id")?.substringAfterLast('/'))
        if (label !in names.map { it.replace("&amp;","&").replace("&quot;","\"").replace("&apos;","'") }) return@mapNotNull null
        val bounds = Regex("""\[(\d{1,5}),(\d{1,5})]\[(\d{1,5}),(\d{1,5})]""")
            .matchEntire(xml.attr("bounds").orEmpty()) ?: return@mapNotNull null
        val (left,top,right,bottom) = bounds.groupValues.drop(1).map(String::toInt)
        if (right <= left || bottom <= top) null else TapPoint((left+right)/2,(top+bottom)/2)
    }.distinct().singleOrNull()
}

/** Only interact with labels explicitly listed in the mission on the selected test device. */
internal suspend fun DevelopmentRun.deviceJourney(apk: PreviewPackage, root: File, journey: String): ToolOutcome {
    val id = apk.packageName
    require(id.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")))
    val relative = apk.file.relativeTo(root).invariantSeparatorsPath
    require(relative.matches(Regex("[A-Za-z0-9_/-]+\\.apk")) && apk.digest.matches(Regex("[0-9a-fA-F]{64}")))
    val devices = command("adb get-serialno")
    val serial = devices.text.lines().drop(1).map { it.trim() }.filter { it.isNotEmpty() }.singleOrNull()
    require(devices.ok && serial != null && serial.matches(Regex("[a-zA-Z0-9_.:][a-zA-Z0-9_.:-]{0,127}")) && serial != "unknown") {
        "Pair one authorized test device in Analyze and retry."
    }
    check(gate.review("Test $id on $serial?", "Installs or updates the debug APK and launches it. Use a test account. The listed taps can change app data. Review all steps, including any proposed by the model. Only test results and crash excerpts are returned to the model. A screenshot stays in build/astracode.\n$journey","Install and test")) {
        "Device test declined"
    }
    val adb = "adb -s $serial"
    val focus = """$adb shell dumpsys window windows | grep -F 'mCurrentFocus' | grep -F ' $id/' >/dev/null"""
    val launch = command("""set -e
echo '${apk.digest}  $relative' | sha256sum -c -
$adb install -r '$relative'
$adb shell monkey -p $id -c android.intent.category.LAUNCHER 1
sleep 3
$adb shell pidof -s $id""")
    val pid = launch.text.trim().lines().last().trim()
    if (!launch.ok || !pid.matches(Regex("\\d{1,9}"))) return ToolOutcome("Could not launch $id · " + launch.text.takeLast(450),false)
    val steps = journey.lines().filter { it.isNotBlank() }
    suspend fun failure(reason: String): ToolOutcome {
        val logs = command("$adb logcat -b crash -d --pid=$pid -t 24")
        return ToolOutcome(reason + "\n" + cleaned(logs.text).takeLast(1600),false)
    }
    for ((i,step) in steps.withIndex()) {
        currentCoroutineContext().ensureActive()
        // Exclude other windows and passwords. Reduce the hierarchy before terminal excerpt limits.
        val tree = command("""set -e
$focus
$adb exec-out uiautomator dump /dev/tty | sed 's/<node /\n<node /g' | grep -F 'package="$id"' | grep -F 'password="false"' | sed -E 's/ (index|class|checkable|checked|focusable|focused|scrollable|long-clickable|selected|clickable)="[^"]*"//g'""",privateOutput = true)
        val point = visibleTarget(tree.text,id,step.substringAfter(' '))
        if (!tree.ok || "truncated" in tree.text.lowercase() || point == null) return failure("Step ${i+1} failed · missing or ambiguous label for $step")
        if (step.startsWith("Tap ")) {
            val tap = command("$focus && $adb shell input tap ${point.x} ${point.y} && sleep 1")
            if (!tap.ok) return failure("App lost focus before tap ${i+1}")
        }
        event("Device step ${i+1} passed · $step")
    }
    val final = command("""set -e
$focus
$adb shell pidof -s $id | grep -w $pid
mkdir -p build/astracode
file=$(mktemp build/astracode/mission-XXXXXXXX.png)
$adb exec-out screencap -p > "${'$'}file"
test -s "${'$'}file"
echo "${'$'}file" """)
    if (!final.ok) return failure("Launch verification failed or app stopped")
    return ToolOutcome("$id stayed in foreground · ${steps.size} UI steps passed · " + final.text.trim().lines().last().take(150),true)
}
