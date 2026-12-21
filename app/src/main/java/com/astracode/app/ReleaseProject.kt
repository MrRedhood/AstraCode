package com.astracode.app

private val codeLine = Regex("""(?m)^([ \t]*versionCode[ \t]*=?[ \t]*)(\d+)(?=[ \t]*;?[ \t]*(?://[^\n]*)?\r?$)""")
private val nameLine = Regex("""(?m)^([ \t]*versionName[ \t]*=?[ \t]*)(["'])([\w.+-]+)\2(?=[ \t]*;?[ \t]*(?://[^\n]*)?\r?$)""")
private val targetLine = Regex("""(?m)^\s*targetSdk(?:Version)?[ \t]*=?[ \t]*(\d+)\b""")
private val packageLine = Regex("""(?m)^\s*applicationId[ \t]*=?[ \t]*["']([a-zA-Z][\w.]+)["']""")
private val appTag = Regex("""<application(?=\s|/?>)[^>]*>""")
private val permissionName = Regex("""<uses-permission\s+android:name\s*=\s*["']([\w.]+)["']\s*/>""")

internal fun nextRelease(text: String, code: String, name: String): String {
    val c = requireNotNull(codeLine.findAll(text).singleOrNull()) { "Expected one literal versionCode" }
    val n = requireNotNull(nameLine.findAll(text).singleOrNull()) { "Expected one literal versionName" }
    require(code.matches(Regex("[1-9][0-9]{0,9}")) && code.toLong() in (c.groupValues[2].toLong()+1)..2100000000L) { "Increase the numeric version code" }
    require(name.matches(Regex("[a-zA-Z0-9_.+-]{1,64}"))) { "Use a simple version name" }
    return listOf(c.groups[2]!! to code,n.groups[3]!! to name).sortedByDescending { it.first.range.first }
        .fold(text) { acc, (old,value) -> acc.replaceRange(old.range,value) }
}

internal fun permissionsIn(xml: String): Set<String> =
    permissionName.findAll(xml.replace(Regex("(?s)<!--.*?-->"),"")).map { it.groupValues[1] }.toSet()

internal fun manifestUpdate(xml: String, toggles: Map<String,Boolean>, icon: Boolean): String {
    require("<!DOCTYPE" !in xml && "xmlns:android" in xml)
    var result = xml
    for ((name,on) in toggles) {
        require(name.matches(Regex("[a-zA-Z][a-zA-Z0-9_.]+")))
        if (on == (name in permissionsIn(result))) continue
        if (!on) {
            val old = permissionName.findAll(result).singleOrNull { it.groupValues[1] == name }
            require(old != null) { "Review duplicate permission in the editor" }
            result = result.removeRange(old.range)
        } else {
            require(name !in result) { "Review existing conditional or commented declaration of $name" }
            val index = requireNotNull(appTag.findAll(result).singleOrNull()).range.first
            result = result.replaceRange(index,index,"<uses-permission android:name=\"$name\" />\n    ")
        }
    }
    if (icon) {
        val tag = requireNotNull(appTag.findAll(result).singleOrNull())
        val attrs = Regex("""android:(icon|roundIcon)\s*=\s*["'][^"']*["']""")
        var value = attrs.replace(tag.value) { "android:${it.groupValues[1]}=\"@mipmap/astra_launcher\"" }
        if (!value.contains("android:icon=")) value = value.replaceFirst("<application","<application android:icon=\"@mipmap/astra_launcher\"")
        result = result.replaceRange(tag.range,value)
    }
    return result
}

internal val iconShapes = linkedMapOf(
    "Star" to "M54,25 L62,44 L83,46 L67,60 L72,81 L54,70 L36,81 L41,60 L25,46 L46,44 Z",
    "Bolt" to "M58,22 L32,58 L50,58 L46,86 L76,46 L57,46 Z",
    "Layers" to "M24,49 L54,30 L84,49 L54,68 Z M24,60 L54,75 L84,60 L84,67 L54,83 L24,67 Z"
)

internal fun iconResources(shape: String, color: String): Map<String,String> {
    require(color.matches(Regex("#[0-9a-fA-F]{6}")))
    val path = iconShapes.getValue(shape)
    val ns = """xmlns:android="http://schemas.android.com/apk/res/android" """
    fun vector(base: String) = """<vector ${ns}android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    $base
    <path android:fillColor="#FFFFFF" android:pathData="$path"/>
</vector>"""
    return mapOf(
        "drawable/astra_foreground.xml" to vector(""),
        "mipmap-anydpi-v26/astra_launcher.xml" to """<adaptive-icon $ns>
    <background android:drawable="@color/astra_background"/>
    <foreground android:drawable="@drawable/astra_foreground"/>
</adaptive-icon>""",
        "values/astra_icon.xml" to """<resources><color name="astra_background">$color</color></resources>""",
        "mipmap-anydpi-v21/astra_launcher.xml" to vector("""<path android:fillColor="$color" android:pathData="M0,0 H108 V108 H0 Z"/>""")
    )
}

internal fun readiness(gradle: String, xml: String, target: Int): String = buildString {
    val sdk = targetLine.findAll(gradle).singleOrNull()?.groupValues?.get(1)?.toIntOrNull()
    appendLine("Application · " + (packageLine.find(gradle)?.groupValues?.get(1) ?: "Check resolved applicationId"))
    appendLine("Version · " + (nameLine.find(gradle)?.groupValues?.get(3) ?: "Check versionName") + " (" +
        (codeLine.find(gradle)?.groupValues?.get(2) ?: "Check versionCode") + ")")
    appendLine(when {
        sdk == null -> "Verify resolved target SDK ≥ $target"
        sdk < target -> "Raise target SDK from $sdk to $target or higher"
        else -> "Target SDK $sdk meets selected minimum $target"
    })
    if ("android:icon" !in xml) appendLine("Add a launcher icon")
    if (Regex("""android:debuggable\s*=\s*["']true""").containsMatchIn(xml)) appendLine("Remove android:debuggable from release")
    if ("android.intent.action.MAIN" !in xml) appendLine("Check launcher entry point")
    appendLine("Review declared permissions and Data safety answers")
    appendLine("Verify the merged release manifest, version code and upload certificate against Play Console. Export a verified signed AAB in Release signing.")
}

// Only add non-exported components. Intent filters and public entry points need explicit source edits.
internal fun addComponent(xml: String, kind: String, component: String): String {
    require(kind in setOf("activity","service","receiver"))
    require(component.matches(Regex("""\.?[a-zA-Z_][\w]*(?:\.[a-zA-Z_][\w]*)*"""))) { "Enter a class name such as .DetailsActivity" }
    require(!Regex("""android:name\s*=\s*["']${Regex.escape(component)}["']""").containsMatchIn(xml)) { "Already declared" }
    val closing = Regex("</application\\s*>").findAll(xml).singleOrNull()
    requireNotNull(closing) { "Use the editor for a self-closing or ambiguous application declaration" }
    val declaration = "    <$kind android:name=\"$component\" android:exported=\"false\" />\n    "
    return xml.replaceRange(closing.range.first,closing.range.first,declaration)
}
