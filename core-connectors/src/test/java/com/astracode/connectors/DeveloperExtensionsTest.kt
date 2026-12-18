package com.astracode.connectors

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class DeveloperExtensionsTest {
    private fun archive(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (path, body) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    @Test fun vsixOnlyImportsDeclaredData() {
        val input = archive(
            "extension/package.json" to """{"name":"Test","version":"1","main":"run.js","contributes":{"snippets":[{"language":"kotlin","path":"./k.json"}]}}""",
            "extension/run.js" to "throw Error()",
            "extension/k.json" to "{\"Example\":{\"prefix\":[\"ex\"],\"body\":[\"fun \${1:name}() {\",\"\$TM_SELECTED_TEXT\$0}\"]}}",
        )
        val ext = DeveloperExtensions.parse("demo.vsix", input)
        assertEquals(64, ext.digest.length)
        val snippet = ext.snippets.single()
        assertTrue(snippet.matches("Main.kt"))
        assertFalse(snippet.matches("Main.py"))
        assertEquals("fun name() {\ntest}" to (4..7), snippet.expand("test"))
    }

    @Test fun noArchiveEscapeOrExecutableOnlyPackage() {
        assertFails { DeveloperExtensions.parse("bad.zip", archive("../SKILL.md" to "example")) }
        assertFails { DeveloperExtensions.parse("bad.vsix", archive("extension/package.json" to """{"main":"run.js"}""")) }
        assertFails { DeveloperExtensions.parse("one.md", "x".repeat(8193).byteInputStream()) }
    }

    @Test fun skillFrontMatterIsNotAPrompt() {
        val ext = DeveloperExtensions.parse("rules.zip", archive("example/SKILL.md" to "---\nname: Plan\n---\nInspect tests."))
        assertEquals("Plan", ext.name)
        assertEquals("Inspect tests.", ext.skill)
    }
}
