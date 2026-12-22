package com.astracode.app

import kotlinx.coroutines.*
import org.json.JSONObject

internal fun adbPrefix(serial:String):String {
    require(serial.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}"))) { "Select one authorized device" }
    return "adb -s $serial"
}
internal fun checkedPackage(id:String):String {
    require(id.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+"))) { "Enter an Android package ID" }
    return id
}
internal fun pairedDevices(text:String) = text.lines().mapNotNull { line ->
    Regex("""^([a-zA-Z0-9][\w.:-]{0,127})\s+device(?:\s.*)?$""").matchEntire(line.trim())?.groupValues?.get(1)
}.distinct()

internal fun screenLabels(xml:String,pkg:String):Map<String,TapPoint> {
    val labels = Regex("""\s(?:text|content-desc|resource-id)="([^"]{1,160})"""").findAll(xml)
        .map { it.groupValues[1].substringAfterLast(":id/").replace("&amp;","&").replace("&quot;","\"").replace("&apos;","'") }
        .filter { it.isNotBlank() && it.length<=100 && it==cleaned(it) && it.none(Char::isISOControl) }
        .distinct().take(100)
    return labels.mapNotNull { label -> visibleTarget(xml,pkg,label)?.let { label to it } }.toMap()
}

internal fun focusGuard(adb:String,id:String) =
    "$adb shell dumpsys window windows | grep -F 'mCurrentFocus' | grep -F ' ${checkedPackage(id)}/' >/dev/null"

internal suspend fun DevelopmentRun.deviceStep(serial:String,pkg:String,step:String):List<String> {
    val adb = adbPrefix(serial)
    val guard = focusGuard(adb,pkg)
    val tree = command("$guard && $adb exec-out uiautomator dump /dev/tty",privateOutput=true)
    check(tree.ok && "</hierarchy>" in tree.text) { "Open the test app and check the connection. A complete UI hierarchy is required." }
    val targets = withContext(Dispatchers.Default) { screenLabels(tree.text,pkg) }
    if (step.isNotEmpty()) {
        val point = requireNotNull(targets[step.substringAfter(' ')]) { "Target missing or ambiguous" }
        if (step.startsWith("Tap ")) {
            val result = command("$guard && $adb shell input tap ${point.x} ${point.y} && sleep 1")
            require(result.ok) { "Tap failed" }
        } else require(step.startsWith("Expect "))
    }
    return targets.keys.toList()
}

internal suspend fun DevelopmentRun.runMatrix(devices:List<String>,pkg:String,journey:String):String {
    require(devices.size in 1..8 && journey.isNotBlank())
    devices.forEach(::adbPrefix)
    checkedPackage(pkg)
    MissionSpec(device=true,journey=journey).validate()
    check(gate.review("Replay on ${devices.size} devices?", "Launch installed $pkg and interact with test data on "+devices.joinToString()+"\n$journey","Run checks"))
    val results = mutableListOf<String>()
    for (serial in devices) {
        currentCoroutineContext().ensureActive()
        val adb = adbPrefix(serial)
        try {
            status="Testing $serial"
            val info = command("$adb shell getprop ro.build.version.sdk && $adb shell wm size && $adb shell monkey -p $pkg -c android.intent.category.LAUNCHER 1 >/dev/null && sleep 2")
            require(info.ok) { "Launch failed" }
            val steps = journey.lines().filter(String::isNotBlank)
            for ((index,step) in steps.withIndex()) {
                deviceStep(serial,pkg,step)
                event("$serial · passed step ${index+1}")
            }
            results.add("Passed · $serial · API "+info.text.substringAfter('\n').trim()+" · ${steps.size} steps")
        } catch (e:CancellationException) { throw e }
        catch (e:Exception) {
            if (e.message=="Command declined" || e.message=="Command budget exhausted") throw e
            results.add("Failed · $serial · "+e.message.orEmpty().take(150))
        }
    }
    return results.joinToString("\n")
}

internal fun appFileCommand(serial:String,pkg:String,path:String,read:Boolean):String {
    val directory = path.trim('/')
    require(directory.isBlank() || directory.split('/').all { it.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,99}")) }) {
        "Use a relative path inside files/"
    }
    val base = adbPrefix(serial)+" exec-out run-as "+checkedPackage(pkg)
    val target = if (directory.isBlank()) "files" else "files/$directory"
    return if (read) "$base head -c 12000 $target" else "$base ls -lap $target"
}

internal fun profileCommand(serial:String,pkg:String,launch:Boolean):String {
    val adb = adbPrefix(serial)
    val id = checkedPackage(pkg)
    return buildString {
        appendLine("set -e")
        if (launch) {
            appendLine("activity=$($adb shell cmd package resolve-activity --brief $id | tail -1 | tr -d '\\r')")
            appendLine("[[ \"${'$'}activity\" == $id/* ]] || exit 1")
            appendLine("$adb shell am start -S -W -n \"${'$'}activity\" | grep -E 'TotalTime|WaitTime|Status'")
            appendLine("sleep 2")
        }
        appendLine("pid=$($adb shell pidof -s $id | tr -d '\\r')")
        appendLine("[[ \"${'$'}pid\" =~ ^[0-9]+$ ]] || exit 1")
        appendLine("$adb shell dumpsys meminfo $id | grep -E 'TOTAL PSS:|TOTAL +[0-9]|TOTAL RSS:' || true")
        appendLine("$adb shell dumpsys gfxinfo $id | grep -E 'Total frames rendered|Janky frames:|90th percentile|99th percentile' | head -8 || true")
        appendLine("$adb shell dumpsys cpuinfo | grep -F \"${'$'}pid/$id:\" | head -1 || true")
        appendLine("echo Crashes-in-buffer")
        appendLine("$adb logcat -b crash -d -t 400 | grep -Fc 'Process: $id,' || true")
    }
}

internal fun metrics(text:String):Map<String,String> {
    val rules = mapOf("CPU" to """([\d.]+%)\s+\d+/""","PSS · KiB" to """TOTAL(?: PSS:)?\s+(\d+)""",
        "RSS · KiB" to """TOTAL RSS:\s*(\d+)""","Frames" to """Total frames rendered:\s*(\d+)""",
        "Janky" to """Janky frames:\s*([^\n]+)""","P90" to """90th percentile:\s*(\d+ms)""",
        "Start · ms" to """TotalTime:\s*(\d+)""","Crashes in log" to """Crashes-in-buffer\s+(\d+)""")
    val launched = Regex("""(?m)^Status:\s*ok\s*$""",RegexOption.IGNORE_CASE).containsMatchIn(text)
    return rules.mapNotNull { (key,pattern) ->
        if (key == "Start · ms" && !launched) null else Regex(pattern).find(text)?.groupValues?.get(1)?.let { key to it.trim() }
    }.toMap()
}

internal suspend fun MainActivity.reviewImport(report:String):Boolean = withContext(Dispatchers.Main) {
    val answer = CompletableDeferred<Boolean>()
    val dialog = android.app.AlertDialog.Builder(this@reviewImport)
        .setTitle("Import compatibility")
        .setMessage(report)
        .setPositiveButton("Import") { _,_ -> answer.complete(true) }
        .setNegativeButton("Cancel") { _,_ -> answer.complete(false) }
        .setOnCancelListener { answer.complete(false) }.show()
    try { answer.await() } finally { dialog.dismiss() }
}
