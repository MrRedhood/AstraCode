package com.astracode.app

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class EngineeringTest {
    @Test fun restoreKeepsLaterFilesUnlessExactWasSelected() {
        val current=mapOf("extra.kt" to "later","old.kt" to "changed")
        val saved=mapOf("old.kt" to "original","lost.kt" to "found")
        val safe=restoration(current,saved,false)
        assertEquals(setOf("old.kt","lost.kt"),safe.map { it.path }.toSet())
        assertEquals("original",safe.single { it.path=="old.kt" }.after)
        assertEquals("extra.kt",restoration(current,saved,true).single { it.after==null }.path)
    }

    @Test fun missionRolesAreBoundedAndOldPlansStillLoad() {
        val plan=org.json.JSONObject("""{"tasks":[{"task":"design","files":["Main.kt"],"role":"Visual designer"},{"task":"test","files":["Test.kt"]}]}""")
        val parsed = assignments(plan)
        assertEquals(listOf("Visual designer","Developer"),parsed.map { it.role })
        assertEquals(ProjectSpecialty.Tests,parsed[1].specialty)
        assertEquals("Test specialist",parsed[1].specialistLabel)
    }

    @Test fun buildsXmlInDropOrderWithoutInjectingAttributes() {
        val views=widgetTypes.mapIndexed { i,type -> Widget(i+1,type,"Say \"hello\" & <world>") }
        val reordered=reorder(views,2,-4)
        val xml=designXml(reordered)
        val parsed=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        assertTrue(xml.indexOf("<Button")<xml.indexOf("<TextView"))
        assertEquals(1,parsed.getElementsByTagName("Button").length)
        assertEquals(0,parsed.getElementsByTagName("world").length)
        assertTrue(runCatching { designXml(listOf(Widget(1,"View /><Other",""))) }.isFailure)
        assertTrue(runCatching { designXml(views+views) }.isFailure)
    }

    @Test fun browserPlansHaveOnlySupportedStepsAndEscapedValues() {
        val steps=browserSteps("Fill search sample query\nTap Search\nExpect Results")
        assertEquals("sample query",steps.first().value)
        assertTrue(steps[0].script().contains("HTMLTextAreaElement"))
        assertTrue(steps[1].script().contains("matches.length !== 1"))
        assertTrue(steps[2].script().contains("innerText.includes"))
        assertTrue(browserSteps("Tap \"hello\"").first().script().contains("\\\"hello\\\""))
        listOf("Run script","Fill id","Tap","Fill #bad test","Tap Go\n".repeat(17)).forEach {
            assertTrue(runCatching { browserSteps(it) }.isFailure)
        }
    }

    @Test fun guideTracksApiAndIgnoresItself() {
        val files=mapOf("Auth.kt" to "class CredentialStore\nfun authenticate() {}",
            "Routes.kt" to "class Routes(val auth: CredentialStore)")
        val lens=ProjectLens(files)
        assertTrue(lens.discover("where does login happen").any { it.name=="authenticate" })
        val guide=projectGuide(files)
        assertTrue("authenticate" in guide && "Auth.kt" in guide && "References" in guide)
        assertEquals(guide,projectGuide(files+("docs/ASTRACODE.md" to guide)))
    }

    @Test fun healthFlagsConflictsAndUnpinnedLibraries() {
        val h=healthOf(mapOf("test/AuthTest.kt" to "if (x) return // FIXME",
            "app/build.gradle" to "implementation 'lib:test:3.+'",
            "Auth.kt" to "<<<<<<< HEAD\nold\n=======\nnew\n>>>>>>> merge"))
        assertEquals(1,h.notes)
        assertEquals(1,h.testFiles)
        assertEquals(listOf("Auth.kt"),h.conflicts)
        assertEquals(1,h.risks.size)
        assertEquals(1,h.busiest.first().second)
    }
}
