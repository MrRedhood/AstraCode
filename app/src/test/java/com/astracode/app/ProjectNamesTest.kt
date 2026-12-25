package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class ProjectNamesTest {
    @Test fun displayNameValidationPreservesUnicodeAndPunctuationButNotControls() {
        assertNull(projectNameProblem("  किरण's @Lab & <tools> 100%  "))
        assertNull(projectNameProblem("🧪 Project"))
        assertNull(projectNameProblem("a".repeat(80)))
        assertNotNull(projectNameProblem("a".repeat(81)))
        assertNotNull(projectNameProblem("   "))
        assertNotNull(projectNameProblem("abc\nxyz"))
        assertNotNull(projectNameProblem("abc\u202exyz"))
        assertNotNull(projectNameProblem("bad\ud800"))
        assertEquals("cafe-lab-42",projectMachineSlug(" Café / Lab #42 "))
        assertEquals("astra-project",projectMachineSlug("किरण"))
        assertTrue(projectMachineSlug("A".repeat(80)).matches(Regex("[a-z0-9][a-z0-9-]{0,59}")))
    }

    @Test fun exactSafeMarkupAndPackageNamesDoNotIntroduceCodeOrLockMismatch() {
        val name="Astra & <Lab> \"quote\""
        assertEquals("Astra &amp; &lt;Lab&gt; &quot;quote&quot;",escapeProjectMarkup(name))
        val manifest=JSONObject(namedNodeStarterMetadata(
            """{"name":"old","version":"1.0.0","scripts":{"build":"node build.js"}}""",name,false))
        val lock=JSONObject(namedNodeStarterMetadata(
            """{"name":"old","version":"1.0.0","packages":{"":{"name":"old","version":"1.0.0"}}}""",name,true))
        assertEquals("astra-lab-quote",manifest.getString("name"))
        assertEquals(manifest.getString("name"),lock.getString("name"))
        assertEquals(manifest.getString("name"),lock.getJSONObject("packages").getJSONObject("").getString("name"))
        assertEquals("node build.js",manifest.getJSONObject("scripts").getString("build"))
        assertEquals("1.0.0",lock.getJSONObject("packages").getJSONObject("").getString("version"))
    }

    @Test fun androidLabelEscapesBothResourceAndXmlSyntax() {
        val name="@Astra  Lab & <note> \"Q\" 's 100% ? \\ test"
        val xml=androidProjectLabelXml(name)
        val document=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(org.xml.sax.InputSource(java.io.StringReader(xml)))
        val string=document.getElementsByTagName("string").item(0) as org.w3c.dom.Element
        assertEquals(PROJECT_LABEL_RESOURCE_NAME,string.getAttribute("name"))
        assertEquals("false",string.getAttribute("formatted"))
        assertEquals("false",string.getAttribute("translatable"))
        val expected=buildString{
            append('"');name.forEach{ch->if(ch in setOf('\\','"','\'','@','?'))append('\\');append(ch)};append('"')
        }
        assertEquals(expected,string.textContent)
    }

    @Test fun actualSdkCompilesAndLinksNamedProjectLabelResource() {
        val sdk=(System.getenv("ANDROID_HOME")?:System.getenv("ANDROID_SDK_ROOT"))?.let(::File)
        val aapt=sdk?.resolve("build-tools/36.0.0/aapt2")
        val androidJar=sdk?.resolve("platforms/android-36/android.jar")
        Assume.assumeTrue("Android SDK build tools required for actual resource link",
            aapt?.canExecute()==true&&androidJar?.isFile==true)
        val root=Files.createTempDirectory("named-android-label").toFile()
        try{
            val values=root.resolve("res/values").apply{mkdirs()}
            values.resolve("astracode_name.xml").writeText(androidProjectLabelXml("@Astra  Lab & <note> \"Q\" 's 100% ? \\ test"))
            root.resolve("AndroidManifest.xml").writeText(
                "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"dev.astra.namefixture\">"+
                    "<application android:label=\"@string/$PROJECT_LABEL_RESOURCE_NAME\"/></manifest>")
            fun run(vararg args:String){
                val output=root.resolve("tool-output.txt")
                val process=ProcessBuilder(listOf(requireNotNull(aapt).absolutePath)+args)
                    .directory(root).redirectErrorStream(true).redirectOutput(output).start()
                if(!process.waitFor(20,TimeUnit.SECONDS)){
                    process.destroyForcibly();throw AssertionError("Android resource tool timed out")
                }
                assertEquals(output.readText(),0,process.exitValue())
            }
            run("compile","--dir",root.resolve("res").absolutePath,"-o",root.resolve("compiled.zip").absolutePath)
            run("link","-I",requireNotNull(androidJar).absolutePath,"--manifest",
                root.resolve("AndroidManifest.xml").absolutePath,"-o",root.resolve("named.apk").absolutePath,
                root.resolve("compiled.zip").absolutePath)
            assertTrue(root.resolve("named.apk").length()>0)
        }finally{root.deleteRecursively()}
    }
}
