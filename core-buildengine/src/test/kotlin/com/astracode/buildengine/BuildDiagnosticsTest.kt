package com.astracode.buildengine

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class BuildDiagnosticsTest {
    @Test
    fun mapsKotlinAndJavaCompilerErrorsToWorkspaceRelativePaths() {
        val root = java.nio.file.Files.createTempDirectory("astracode-diagnostics-").toFile()
        try {
            val sourceDirectory = File(root, "src/main")
            assertTrue(sourceDirectory.mkdirs())
            val kotlinFile = File(sourceDirectory, "Main.kt")
            val javaFile = File(sourceDirectory, "Helper.java")
            kotlinFile.writeText("fun main() = Unit")
            javaFile.writeText("class Helper {}")

            val output = buildString {
                append("e: ")
                append(kotlinFile.toURI())
                appendLine(": (7, 4): Unresolved reference")
                append(javaFile.absolutePath)
                appendLine(":12: error: cannot find symbol")
                append("/outside/NotInWorkspace.java:4: error: hidden")
            }

            val diagnostics = BuildDiagnosticParser().parse(output, root)
            assertEquals(2, diagnostics.size)
            assertEquals("src/main/Main.kt", diagnostics[0].path)
            assertEquals(7, diagnostics[0].line)
            assertEquals(4, diagnostics[0].column)
            assertEquals(BuildDiagnosticSeverity.ERROR, diagnostics[0].severity)
            assertEquals("src/main/Helper.java", diagnostics[1].path)
            assertEquals(12, diagnostics[1].line)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun recognizesModernKotlinAndClangLocations() {
        val root = java.nio.file.Files.createTempDirectory("diagnostics").toFile()
        try {
            val result = BuildDiagnosticParser().parse(
                "e: app/build.gradle.kts:4:18 Unresolved symbol\n" +
                    "w: src/App.kt:12:1: Deprecated\n" +
                    "src/hello.cpp:7:3: error: missing include", root,
            )
            assertEquals(listOf("app/build.gradle.kts", "src/App.kt", "src/hello.cpp"), result.map { it.path })
            assertEquals(listOf(18, 1, 3), result.map { it.column })
            assertEquals(BuildDiagnosticSeverity.WARNING, result[1].severity)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun recognizesFlutterTypeScriptAndColoredNativeOutput() {
        val root = java.nio.file.Files.createTempDirectory("diagnostics").toFile()
        try {
            val issues = BuildDiagnosticParser().parse(
                "lib/main.dart:21:9: Error: Not found\n" +
                    "src/App.tsx(15,4): error TS2304: Cannot find name 'Button'\n" +
                    "\u001B[31msrc/Main.cxx:10:1: warning: unused result\u001B[0m\n" +
                    "../external.dart:12:4: Error: ignored\n" +
                    "lib/Main.kt:0:3: error: invalid\n", root,
            )
            assertEquals(listOf("lib/main.dart", "src/App.tsx", "src/Main.cxx"), issues.map { it.path })
            assertEquals(listOf(21, 15, 10), issues.map { it.line })
            assertEquals(listOf(9, 4, 1), issues.map { it.column })
            assertEquals("TS2304: Cannot find name 'Button'", issues[1].message)
            assertEquals("unused result", issues[2].message)
            assertEquals(BuildDiagnosticSeverity.WARNING, issues[2].severity)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun recognizesAgpAaptResourceErrorsRangesAndWarningsWithoutInventingSourceLinks() {
        val root = java.nio.file.Files.createTempDirectory("diagnostics-aapt").toFile()
        val external = java.nio.file.Files.createTempFile("aapt-external-", ".xml").toFile()
        try {
            val xml = File(root, "app/src/main/res/layout/activity_main.xml").apply {
                parentFile.mkdirs()
                writeText("<View/>")
            }
            val output = listOf(
                "ERROR: ${xml.absolutePath}:7:4-9:20: AAPT: error: resource drawable/missing not found.",
                "WARNING: ${xml.toURI()}:8:5: AAPT2: warning: unknown attribute.",
                "${xml.absolutePath}:9: AAPT: error: invalid value.",
                "${xml.absolutePath}:10: error: plain resource parser diagnostic.",
                "ERROR: ${external.absolutePath}:3:1: AAPT: error: outside workspace.",
                "ERROR: example-mergeDebugResources-1:/values/values.xml:99: AAPT: error: virtual merged resource.",
                "ERROR: app/src/main/res/values/missing.xml:7: AAPT: error: missing path.",
                "ERROR: ${xml.absolutePath}:0:5: AAPT: error: invalid line.",
                "ERROR: ${xml.absolutePath}:7:0: AAPT: error: invalid column.",
                "ERROR: ${xml.absolutePath}:7:5-9:0: AAPT: error: invalid range.",
                "ERROR: ${xml.absolutePath}:7:999999999999: AAPT: error: overflowing column.",
                "e: build.gradle.kts: (4, 2): Unresolved reference"
            ).joinToString("\n")
            val parsed = BuildDiagnosticParser().parse(output, root)
            assertEquals(5, parsed.size)
            assertEquals(List(4) { "app/src/main/res/layout/activity_main.xml" } + "build.gradle.kts", parsed.map { it.path })
            assertEquals(listOf(7, 8, 9, 10, 4), parsed.map { it.line })
            assertEquals(listOf(4, 5, null, null, 2), parsed.map { it.column })
            assertEquals(BuildDiagnosticSeverity.WARNING, parsed[1].severity)
            assertEquals("resource drawable/missing not found.", parsed[0].message)
            assertTrue(parsed[0].rawLine.startsWith("ERROR: "))
        } finally {
            root.deleteRecursively()
            external.delete()
        }
    }

    @Test
    fun recognizesManifestMergerRangesAndOneBoundedDetailWithoutInventingLinks() {
        val root = java.nio.file.Files.createTempDirectory("diagnostics-manifest").toFile()
        val outside = java.nio.file.Files.createTempDirectory("manifest-outside").toFile()
        try {
            val manifest = File(root, "app/src/main/AndroidManifest.xml").apply {
                parentFile.mkdirs()
                writeText("<manifest/>")
            }
            val generated = File(root, "app/build/intermediates/AndroidManifest.xml").apply {
                parentFile.mkdirs()
                writeText("<manifest/>")
            }
            val nonManifest = File(root, "app/src/main/res/layout/main.xml").apply {
                parentFile.mkdirs()
                writeText("<View/>")
            }
            val external = File(outside, "AndroidManifest.xml").apply { writeText("<manifest/>") }
            // A real AGP manifest-merger location has whitespace before its
            // severity, e.g. file.xml:7:9-16:20 Error (unlike AAPT syntax).
            val output = listOf(
                "${manifest.absolutePath}:7:9-16:20 Error:",
                "\tThe activity requires an explicit android:exported value.",
                "\tAdditional notes stay in the raw log.",
                "${manifest.toURI()}:8:5-9 Warning: Review duplicate declaration.",
                "app/src/main/AndroidManifest.xml:12 Error:",
                "    e: src/Next.kt:2:1 Unresolved reference",
                "${external.absolutePath}:3:1 Error: Outside.",
                "${generated.absolutePath}:3:1 Error: Generated output.",
                "${nonManifest.absolutePath}:3:1 Error: Non-manifest XML.",
                "app-mergeDebugManifest-1:/AndroidManifest.xml:3:1 Error: Virtual alias.",
                "app/src/debug/AndroidManifest.xml:3:1 Error: Missing file.",
                "${manifest.absolutePath}:0:1 Error: Invalid line.",
                "${manifest.absolutePath}:3:0 Error: Invalid column.",
                "${manifest.absolutePath}:3:4-2:5 Error: Reversed range.",
                "${manifest.absolutePath}:3:4-3:2 Error: Reversed columns.",
                "${manifest.absolutePath}:3:4-4:0 Error: Invalid range.",
                "${manifest.absolutePath}:3:4-999999999999:5 Error: Overflow range.",
                "${manifest.absolutePath}:3:4-3 Warning: Reversed same-line range.",
                "${manifest.absolutePath}:20:3 Warning:"
            ).joinToString("\n")
            val parsed = BuildDiagnosticParser().parse(output, root)
            assertEquals(listOf(
                "app/src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml",
                "app/src/main/AndroidManifest.xml", "src/Next.kt", "app/src/main/AndroidManifest.xml"
            ), parsed.map { it.path })
            assertEquals(listOf(7, 8, 12, 2, 20), parsed.map { it.line })
            assertEquals(listOf(9, 5, null, 1, 3), parsed.map { it.column })
            assertEquals(BuildDiagnosticSeverity.ERROR, parsed[0].severity)
            assertEquals(BuildDiagnosticSeverity.WARNING, parsed[1].severity)
            assertEquals("The activity requires an explicit android:exported value.", parsed[0].message)
            assertEquals("Review duplicate declaration.", parsed[1].message)
            assertTrue(parsed[2].message.contains("see build output"))
            assertEquals("Unresolved reference", parsed[3].message)
            assertTrue(parsed[4].message.contains("see build output"))
            assertTrue(parsed[0].rawLine.endsWith("Error:"))
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun ignoresMalformedAndExternalCompilerLines() {
        val root = java.nio.file.Files.createTempDirectory("astracode-diagnostics-").toFile()
        try {
            val parsed = BuildDiagnosticParser().parse(
                "e: /outside/Other.kt: (2, 1): bad\n" +
                    "not a compiler diagnostic\n" +
                    "src/File.kt:zero: error: malformed",
                root,
            )
            assertTrue(parsed.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun validatesApkArchiveStructureAndComputesSha256() {
        val root = java.nio.file.Files.createTempDirectory("astracode-artifacts-").toFile()
        try {
            val apk = File(root, "app-debug.apk")
            writeZip(apk, mapOf("AndroidManifest.xml" to "manifest".toByteArray()))
            val result = BuildArtifactScanner().scan(root).single()
            assertEquals(BuildArtifactKind.APK, result.kind)
            assertTrue(result.valid)
            assertEquals(64, result.sha256.length)
            assertEquals(apk, result.file)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsAnApkWithoutAndroidManifest() {
        val root = java.nio.file.Files.createTempDirectory("astracode-artifacts-").toFile()
        try {
            val apk = File(root, "broken.apk")
            writeZip(apk, mapOf("classes.dex" to byteArrayOf(1, 2, 3)))
            val result = BuildArtifactScanner().scan(root).single()
            assertFalse(result.valid)
            assertTrue(result.validationMessage.orEmpty().contains("AndroidManifest.xml"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun deniesSymlinkRootsAndNestedFilesAndCanSelectChangedOutputs(){
        val root=java.nio.file.Files.createTempDirectory("build-root").toFile()
        val outside=java.nio.file.Files.createTempDirectory("build-outside").toFile()
        try{
            val old=File(root,"old.apk")
            writeZip(old,mapOf("AndroidManifest.xml" to "old".toByteArray()))
            val prior=BuildArtifactScanner().snapshot(root)
            writeZip(File(outside,"unrelated.apk"),mapOf("AndroidManifest.xml" to "external".toByteArray()))
            java.nio.file.Files.createSymbolicLink(File(root,"link").toPath(),outside.toPath())
            val fresh=File(root,"fresh.apk");writeZip(fresh,mapOf("AndroidManifest.xml" to "new".toByteArray()))
            val scan=BuildArtifactScanner()
            assertTrue(scan.scan(File(root,"link")).isEmpty())
            assertEquals(listOf(fresh),scan.scan(root){it.absolutePath !in prior}.map{it.file})
            assertTrue(scan.scan(root).none{it.file.name=="unrelated.apk"})
            assertFailsWith<InterruptedException>{BuildArtifactScanner(checkCancelled={throw InterruptedException()}).scan(root)}
        }finally{java.nio.file.Files.deleteIfExists(File(root,"link").toPath());root.deleteRecursively();outside.deleteRecursively()}
    }
    @Test fun sameSizeSameTimeReplacementDuringProofCannotBecomeValidEvidence(){
        val root=java.nio.file.Files.createTempDirectory("build-stale-proof").toFile()
        try{
            val target=File(root,"app.apk")
            writeZip(target,mapOf("AndroidManifest.xml" to "verified manifest".toByteArray()))
            val original=target.readBytes()
            val stamp=target.lastModified()
            var swapped=false
            val scan=BuildArtifactScanner(inspectionDirectory=root,checkCancelled={
                if(!swapped&&root.listFiles().orEmpty().any{it.name.startsWith("astra-artifact-proof-")&&it.length()==original.size.toLong()}){
                    val invalid=original.copyOf();invalid[0]=(invalid[0].toInt() xor 1).toByte()
                    target.writeBytes(invalid);check(target.setLastModified(stamp));swapped=true
                }
            })
            assertTrue(scan.scan(root).isEmpty())
            assertTrue(swapped)
            assertTrue(root.listFiles()!!.none{it.name.startsWith("astra-artifact-proof-")})
        }finally{root.deleteRecursively()}
    }

    @Test fun rejectsCorruptCrcAndBoundsCombinedHashing(){
        val root=java.nio.file.Files.createTempDirectory("build-crc").toFile()
        try{
            val target=File(root,"bad.apk")
            val data="manifest-unique-data".toByteArray()
            ZipOutputStream(target.outputStream()).use{zip->
                val entry=ZipEntry("AndroidManifest.xml").apply{method=ZipEntry.STORED;size=data.size.toLong();crc=java.util.zip.CRC32().apply{update(data)}.value}
                zip.putNextEntry(entry);zip.write(data);zip.closeEntry()
            }
            val raw=target.readBytes()
            val at=(0..raw.size-data.size).first{index->data.indices.all{raw[index+it]==data[it]}}
            raw[at]=(raw[at].toInt() xor 1).toByte();target.writeBytes(raw)
            val broken=BuildArtifactScanner().scan(root).single()
            assertFalse(broken.valid)
            assertTrue(broken.validationMessage.orEmpty().contains("ZIP verification"))
            val other=File(root,"good.apk")
            writeZip(other,mapOf("AndroidManifest.xml" to data))
            val limit=maxOf(target.length(),other.length())
            assertEquals(1,BuildArtifactScanner(maximumTotalBytes=limit*2,inspectionDirectory=root).scan(root).size)
            assertTrue(root.listFiles()!!.none{it.name.startsWith("astra-artifact-proof-")})
        }finally{root.deleteRecursively()}
    }

    private fun writeZip(file: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }
}
