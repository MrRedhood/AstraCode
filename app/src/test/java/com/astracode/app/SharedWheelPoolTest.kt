package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.concurrent.TimeUnit

class SharedWheelPoolTest{
    @Test fun pinnedLockValidationAndPlatformScopedKey(){
        val hash="a".repeat(64)
        val raw="example==1.2 --hash=sha256:"+hash+"\n"
        assertEquals(setOf("example"),validateWheelRequirements(raw))
        assertTrue(runCatching{validateWheelRequirements("example>=1.0")}.isFailure)
        assertTrue(runCatching{validateWheelRequirements("--index-url https://evil.invalid\n"+raw)}.isFailure)
        assertTrue(runCatching{validateWheelRequirements(raw+raw)}.isFailure)
        val id=WheelPoolIdentity(hash,"b".repeat(64))
        assertNotEquals(id.key,WheelPoolIdentity(hash,"c".repeat(64)).key)
        val receipt=WheelPoolReceipt(id,"d".repeat(64),1,1)
        assertEquals(receipt,WheelPoolReceipt.decode(receipt.encode()))
        assertTrue(wheelPoolInstall(receipt,"astra-1111111111111111-22222222").contains("--no-index"))
    }
    private fun run(root:File,home:File,script:String):String{
        val p=ProcessBuilder("bash","-c",script).directory(root).redirectErrorStream(true).apply{environment()["HOME"]=home.absolutePath}.start()
        val text=p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(90,TimeUnit.SECONDS));assertEquals(text,0,p.exitValue())
        return text
    }
    @Test fun missingAndLinkedRequirementsCannotPassPoolProbe(){
        val root=Files.createTempDirectory("astra-wheel-guard").toFile()
        try{
            fun probe():Int{
                val p=ProcessBuilder("bash","-c",wheelPoolProbe()).directory(root).redirectErrorStream(true).start()
                assertTrue(p.waitFor(10,TimeUnit.SECONDS))
                return p.exitValue()
            }
            assertNotEquals(0,probe())
            val target=File(root,"real-requirements").apply{writeText("example==1.0\n")}
            Files.createSymbolicLink(File(root,"requirements.txt").toPath(),target.toPath())
            assertNotEquals(0,probe())
        }finally{root.deleteRecursively()}
    }
    @Test fun concurrentPoolPublicationNeverMovesIntoExistingDirectory(){
        val root=Files.createTempDirectory("astra-wheel-publication").toFile()
        try{
            val destination=File(root,WheelPoolIdentity("a".repeat(64),"b".repeat(64)).key)
            val first=File(root,"first").apply{mkdir()}
            File(first,"receipt").writeText("first")
            val identity=WheelPoolIdentity("a".repeat(64),"b".repeat(64))
            val script=wheelPoolDownload(identity).lines().let{lines->
                val start=lines.indexOfFirst{it.startsWith("mv -T -n --")}
                "set -eu\n"+lines.subList(start,start+3).joinToString("\n")
            }
            fun publish(source:File):Int{
                val p=ProcessBuilder("bash","-c",script).apply{
                    environment()["tmp"]=source.path
                    environment()["root"]=root.path
                }.start()
                assertTrue(p.waitFor(10,TimeUnit.SECONDS))
                return p.exitValue()
            }
            assertEquals(0,publish(first));assertFalse(first.exists())
            val second=File(root,"second").apply{mkdir()}
            File(second,"receipt").writeText("second")
            assertNotEquals(0,publish(second));assertTrue(second.isDirectory)
            assertEquals("first",File(destination,"receipt").readText())
            assertEquals(listOf("receipt"),destination.list()!!.toList())
        }finally{root.deleteRecursively()}
    }
    @Test fun realOfflineWheelInstallIntoFreshVenvWithoutNetwork(){
        val root=Files.createTempDirectory("astra-wheel-test").toFile()
        try{
            val home=File(root,"home").apply{mkdir()}
            val project=File(root,"project").apply{mkdir()}
            val wheel=File(root,"astra_fixture-1.0-py3-none-any.whl")
            val metadata="astra_fixture-1.0.dist-info"
            val entries=linkedMapOf("astra_fixture/__init__.py" to "VALUE = 42\n",
                metadata+"/METADATA" to "Metadata-Version: 2.1\nName: astra-fixture\nVersion: 1.0\n",
                metadata+"/WHEEL" to "Wheel-Version: 1.0\nGenerator: astra-fixture\nRoot-Is-Purelib: true\nTag: py3-none-any\n")
            val record=entries.entries.joinToString("\n"){(path,text)->
                val bytes=text.toByteArray()
                val hash=java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
                path+",sha256="+hash+","+bytes.size
            }+"\n"+metadata+"/RECORD,,\n"
            entries[metadata+"/RECORD"]=record
            ZipOutputStream(wheel.outputStream()).use{zip->entries.forEach{(path,text)->zip.putNextEntry(ZipEntry(path));zip.write(text.toByteArray());zip.closeEntry()}}
            val hash=wheel.inputStream().use{cacheDigest(it)}
            File(project,"requirements.txt").writeText("astra-fixture==1.0 --hash=sha256:"+hash+"\n")
            val identity=parseWheelPoolIdentity(run(project,home,wheelPoolProbe()))
            val pool=File(home,".astracode-wheel-pool/"+identity.key).apply{mkdirs()}
            val stored=File(pool,wheel.name);wheel.copyTo(stored)
            val manifest=File(pool,"manifest.sha256").apply{writeText(hash+"  ./"+wheel.name+"\n")}
            val receipt=WheelPoolReceipt(identity,manifest.inputStream().use{cacheDigest(it)},1,1)
            val name="astra-1111111111111111-22222222"
            val output=run(project,home,wheelPoolInstall(receipt,name))
            val path=wheelEnvironmentPath(output,name)
            assertEquals("42",run(project,home,shellQuote(path+"/bin/python")+" -c "+shellQuote("import astra_fixture; print(astra_fixture.VALUE)")).trim())
            assertTrue(File(pool,wheel.name).isFile)
        }finally{root.deleteRecursively()}
    }
}
