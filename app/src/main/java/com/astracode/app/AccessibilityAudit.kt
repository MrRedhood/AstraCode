package com.astracode.app

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class AccessibilityNodeFinding(val ordinal: Int,val role: String,val missingLabel: Boolean,val shortTarget: Boolean)
internal data class AccessibilityAudit(val inspected: Int,val focused: Int,val density: Int?,val fontScale: Float?,val findings: List<AccessibilityNodeFinding>) {
    fun report() = buildString {
        appendLine("Actual Android UI hierarchy · $inspected non-password selected-app nodes, $focused actionable/focusable.")
        appendLine("Density: " + (density?.let { "$it dpi" } ?: "unknown; target size not evaluated") +
            " · font scale: " + (fontScale?.toString() ?: "unknown"))
        appendLine("Potential unlabeled controls: " + findings.count { it.missingLabel } + "; tap targets under 48 dp: " + findings.count { it.shortTarget })
        findings.take(80).forEach { node ->
            appendLine("Node ${node.ordinal} · ${node.role} · " + listOfNotNull(
                "No own or child label".takeIf { node.missingLabel },"Small tap target".takeIf { node.shortTarget }).joinToString(", "))
        }
        if (findings.size > 80) appendLine("${findings.size-80} additional findings omitted.")
        appendLine("Heuristics only: screen-reader focus order, semantics merging, visual contrast and touch delegates require separate verification. No screen text retained or sent.")
    }
}

internal fun auditDeviceHierarchy(raw:String,pkg:String,density:Int?,fontScale:Float?): AccessibilityAudit {
    checkedPackage(pkg)
    require(raw.length in 1..200_000 && !raw.contains("<!DOCTYPE") && !raw.contains("<!ENTITY") && '\u0000' !in raw)
    val start = raw.indexOf("<hierarchy")
    val end = raw.indexOf("</hierarchy>",start)
    require(start >= 0 && end > start) { "Complete hierarchy required." }
    val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false; isValidating = false; isExpandEntityReferences = false }.newDocumentBuilder()
    parser.setEntityResolver { _,_ -> throw org.xml.sax.SAXException("External entity denied") }
    val root = parser.parse(InputSource(StringReader(raw.substring(start,end+"</hierarchy>".length)))).documentElement
    require(root.tagName == "hierarchy")
    val all = root.getElementsByTagName("node")
    require(all.length <= 2000) { "Hierarchy exceeds inspection limit." }
    fun eligible(node: Element) = node.getAttribute("package") == pkg && node.getAttribute("password") != "true"
    fun ownLabel(node: Element) = node.getAttribute("text").isNotBlank() || node.getAttribute("content-desc").isNotBlank()
    val bounds = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")
    val usableDensity = density?.takeIf { it in 80..1000 }
    var inspected=0
    var focused=0
    val findings=mutableListOf<AccessibilityNodeFinding>()
    for (index in 0 until all.length) {
        val node = all.item(index) as Element
        if (!eligible(node)) continue
        inspected++
        if (node.getAttribute("enabled") == "false") continue
        val clickable = node.getAttribute("clickable") == "true" || node.getAttribute("long-clickable") == "true"
        if (!clickable && node.getAttribute("focusable") != "true") continue
        focused++
        val descendants = node.getElementsByTagName("node")
        val hasChildLabel = (0 until descendants.length).any {
            val child = descendants.item(it) as Element
            eligible(child) && ownLabel(child)
        }
        val missing = !ownLabel(node) && !hasChildLabel
        val rectangle = bounds.matchEntire(node.getAttribute("bounds"))?.groupValues?.drop(1)?.map { it.toIntOrNull() }
        val small = if (clickable && usableDensity != null && rectangle != null && rectangle.all { it != null }) {
            val width = rectangle[2]!!.toLong()-rectangle[0]!!.toLong()
            val height = rectangle[3]!!.toLong()-rectangle[1]!!.toLong()
            width > 0 && height > 0 && minOf(width,height) * 160L < 48L * usableDensity
        } else false
        val role = node.getAttribute("class").substringAfterLast('.').takeIf { it.matches(Regex("[A-Za-z0-9_$]{1,64}")) } ?: "Control"
        if (missing || small) findings += AccessibilityNodeFinding(inspected,role,missing,small)
    }
    require(inspected > 0) { "Selected app was not present in the complete hierarchy." }
    return AccessibilityAudit(inspected,focused,usableDensity,fontScale?.takeIf { it.isFinite() && it in .5f..3f },findings)
}

internal suspend fun DevelopmentRun.inspectAccessibility(serial:String,pkg:String): String {
    val adb = adbPrefix(serial)
    val id = checkedPackage(pkg)
    check(gate.review("Inspect selected app accessibility?", "Read the foreground app UI hierarchy and device density/font scale locally. This does not tap, restart, upload or change device settings.", "Inspect"))
    val tree = command(focusGuard(adb,id)+" && $adb exec-out uiautomator dump /dev/tty",privateOutput=true)
    require(tree.ok && "</hierarchy>" in tree.text) { "Open the selected app and capture a complete hierarchy." }
    val config = command("$adb shell wm density && $adb shell settings get system font_scale",privateOutput=true)
    val dpi = if (config.ok) Regex("""(?m)^(?:Override|Physical) density:\s*(\d+)\s*$""").findAll(config.text).lastOrNull()?.groupValues?.get(1)?.toIntOrNull() else null
    val scale = if (config.ok) config.text.lineSequence().map(String::trim).mapNotNull(String::toFloatOrNull).lastOrNull() else null
    return withContext(Dispatchers.Default) { auditDeviceHierarchy(tree.text,id,dpi,scale).report() }
}
