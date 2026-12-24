package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.runBlocking

class PocketOfflineBuildTest {
    private val allocation=PocketBuildAllocation(2,512,null,"test")
    @Test fun requiresExactSupportedInputs(){
        val files=mapOf("app/build.gradle.kts" to "android {\n compileSdk = 36\n}",
            "gradle/wrapper/gradle-wrapper.properties" to "distributionUrl=https\\://services.gradle.org/distributions/gradle-8.14.3-bin.zip")
        assertEquals("8.14.3" to 36,pocketProjectRequirements(PocketTarget.ANDROID,files))
        assertNull(pocketGradleVersion("distributionUrl=https://example/gradle-8.1-rc-bin.zip"))
        assertNull(pocketSdkVersion("compileSdk = versions.sdk"))
        assertTrue(runCatching{pocketProjectRequirements(PocketTarget.NODE,mapOf("package.json" to "{}"))}.isFailure)
    }
    @Test fun nodeRequirementsRejectGitAndUseTheEffectiveRootLock(){
        val manifest="""{"name":"demo","version":"1.0.0","dependencies":{"dep":"1.2.3"}}"""
        val good="""{"name":"demo","version":"1.0.0","lockfileVersion":3,"packages":{"":{"name":"demo","version":"1.0.0","dependencies":{"dep":"1.2.3"}},"node_modules/dep":{"version":"1.2.3","resolved":"https://registry.npmjs.org/dep/-/dep-1.2.3.tgz","integrity":"sha512-AAAAAAAAAAAAAAAAAAAAAAAAAAAA"}}}"""
        val remote=good.replace("https://registry.npmjs.org/dep/-/dep-1.2.3.tgz","git+https://example.invalid/dep.git")
        val ordinary=mapOf("package.json" to manifest,"package-lock.json" to good)
        assertEquals("" to 0,pocketProjectRequirements(PocketTarget.NODE,ordinary))
        assertTrue(runCatching{pocketProjectRequirements(PocketTarget.NODE,ordinary+("npm-shrinkwrap.json" to remote))}.isFailure)
        assertTrue(runCatching{pocketProjectRequirements(PocketTarget.NODE,ordinary+("package-lock.json" to remote))}.isFailure)
        assertTrue(runCatching{pocketProjectRequirements(PocketTarget.NODE,ordinary+("package.json" to manifest.replace("1.2.3","git+https://example.invalid/dep.git")))}.isFailure)
        assertEquals("" to 0,pocketProjectRequirements(PocketTarget.NODE,
            ordinary+mapOf("package-lock.json" to remote,"npm-shrinkwrap.json" to good)))

        // The exact private-file entrypoint may not silently omit an unreadable,
        // invalid, oversized or symlinked shrinkwrap which shadows a good lock.
        val root=Files.createTempDirectory("pocket-node-lock-guard").toFile().canonicalFile
        try{
            FileManagementSystem(root.toPath()).use{storage->
                fun requirements()=runBlocking{pocketProjectRequirements(PocketTarget.NODE,pocketBuildInputs(PocketTarget.NODE,storage,root))}
                File(root,"package.json").writeText(manifest)
                File(root,"package-lock.json").writeText(good)
                assertEquals("" to 0,requirements())
                val shrink=File(root,"npm-shrinkwrap.json")
                shrink.writeText(remote)
                assertTrue(runCatching{requirements()}.isFailure)
                shrink.writeBytes(byteArrayOf(0xff.toByte()))
                assertTrue(runCatching{requirements()}.isFailure)
                shrink.writeBytes(ByteArray(512*1024+1))
                assertTrue(runCatching{requirements()}.isFailure)
                shrink.delete()
                Files.createSymbolicLink(shrink.toPath(),File(root,"package-lock.json").toPath())
                try{assertTrue(runCatching{requirements()}.isFailure)}
                finally{Files.deleteIfExists(shrink.toPath())}
                shrink.writeText(good)
                assertEquals("" to 0,requirements())
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun generatedCommandsAvoidDownloadingWrapperAndRespectLimits(){
        val script=pocketOfflineScript(PocketTarget.ANDROID,"8.14.3",36,emptyMap(),allocation,true)
        assertTrue(script.contains("--offline --no-daemon --build-cache --max-workers=2"))
        assertTrue(script.contains("-Dorg.gradle.jvmargs=-Xmx512m"))
        assertFalse(script.contains("sh gradlew"))
        assertTrue(script.contains(":app:assembleDebug :app:testDebugUnitTest"))
        val node=pocketOfflineScript(PocketTarget.NODE,"",0,emptyMap(),allocation,true)
        assertTrue(node.contains("npm ci --offline --ignore-scripts --no-audit"))
        assertTrue(node.contains("NODE_OPTIONS=--max-old-space-size=512"))
        assertTrue(node.contains("--git=/dev/null"))
        val cmake=pocketOfflineScript(PocketTarget.CMAKE,"",0,emptyMap(),allocation,false)
        assertTrue(cmake.contains("-DFETCHCONTENT_FULLY_DISCONNECTED=ON"))
        assertTrue(cmake.contains("--parallel 2"))
        assertTrue(cmake.contains("--no-tests=error"))
        assertFalse(pocketOfflineScript(PocketTarget.ANDROID,"8.14.3",36,emptyMap(),allocation,false,true).contains(":app:assembleDebug"))
        assertTrue(pocketOfflineScript(PocketTarget.PYTHON,"",0,emptyMap(),allocation,false).contains("PIP_NO_INDEX=1"))
    }
    @Test fun recoveryRequiresExplicitReviewedResume(){
        val o=PocketBuildJob("a".repeat(12),PocketTarget.NODE,"",0,emptyMap(),"dist/index.html","b".repeat(64),true)
        assertEquals(o,recoverPocketQueue(listOf(o)).single())
        val interrupted=recoverPocketQueue(listOf(o.copy(phase=PocketBuildPhase.RUNNING))).single()
        assertEquals(PocketBuildPhase.INTERRUPTED,interrupted.phase)
        assertTrue(interrupted.receipt.contains("explicitly requeue"))
        assertTrue(runCatching{PocketBuildJob(o.id,o.target,"",0,emptyMap(),"../secret",o.source,true)}.isFailure)
    }

    private fun runScript(root:File,script:String):String{
        val proc=ProcessBuilder("bash","-c",script).directory(root).redirectErrorStream(true).start()
        try{
            assertTrue("Local command timed out",proc.waitFor(60,TimeUnit.SECONDS))
            val output=proc.inputStream.bufferedReader().readText()
            assertEquals(output,0,proc.exitValue())
            assertTrue(output,output.lines().any{it.trim()=="ASTRA_OFFLINE_COMMANDS_OK"})
            return output
        }finally{if(proc.isAlive)proc.destroyForcibly()}
    }
    @Test fun realPythonOfflineCompileAndUnittest(){
        val root=Files.createTempDirectory("pocket-real-python").toFile().canonicalFile
        try{
            File(root,"server.py").writeText("def increment(value):\n    return value + 1\n")
            File(root,"test_server.py").writeText("import unittest\nfrom server import increment\nclass TestIncrement(unittest.TestCase):\n    def test_increment(self):\n        self.assertEqual(increment(4), 5)\n")
            val bin=File(root,"fixture-env/bin").apply{mkdirs()}
            File(bin,"python").apply{writeText("#!/bin/sh\nexec python3 \"$@\"\n");setExecutable(true,true)}
            val script=pocketOfflineScript(PocketTarget.PYTHON,"",0,mapOf("python" to bin.parentFile!!.absolutePath),allocation,false)
            val result=runScript(root,script)
            assertTrue(result.contains("Ran 1 test"))
            assertTrue(File(root,"build/server.pyc").length()>0)
        }finally{root.deleteRecursively()}
    }
    @Test fun realCmakeOfflineCompileAndCtest(){
        val root=Files.createTempDirectory("pocket-real-cmake").toFile().canonicalFile
        try{
            File(root,"main.c").writeText("#include <stdio.h>\nint main(void){ puts(\"offline test\"); return 0; }\n")
            File(root,"CMakeLists.txt").writeText("cmake_minimum_required(VERSION 3.16)\nproject(Offline LANGUAGES C)\nadd_executable(hello main.c)\nenable_testing()\nadd_test(NAME hello_test COMMAND hello)\nset_tests_properties(hello_test PROPERTIES PASS_REGULAR_EXPRESSION \"offline test\")\n")
            val script=pocketOfflineScript(PocketTarget.CMAKE,"",0,emptyMap(),allocation,false)
            val result=runScript(root,script)
            assertTrue(result.contains("100% tests passed"))
            assertTrue(File(root,"build/astra-offline/hello").length()>0)
        }finally{root.deleteRecursively()}
    }

    @Test fun realShippedNodeStarterBuildAndTestOffline(){
        val root=Files.createTempDirectory("pocket-real-node").toFile().canonicalFile
        try{
            val asset=listOf(File("src/main/assets/starters/node.json"),File("app/src/main/assets/starters/node.json")).firstOrNull{it.isFile}
                ?:error("Shipped Node starter absent")
            val files=org.json.JSONObject(asset.readText())
            files.keys().forEach{path->
                require(path.matches(Regex("[A-Za-z0-9_.-]+"))&&path !in setOf(".",".."))
                File(root,path).writeText(files.getString(path))
            }
            FileManagementSystem(root.toPath()).use{storage->
                assertEquals("" to 0,runBlocking{pocketProjectRequirements(PocketTarget.NODE,pocketBuildInputs(PocketTarget.NODE,storage,root))})
            }
            val script=pocketOfflineScript(PocketTarget.NODE,"",0,emptyMap(),allocation,false)
            val result=runScript(root,script)
            assertTrue(result.contains("offline starter message and generated page"))
            assertTrue(result.contains("Hello from AstraCode"))
            assertTrue(File(root,"dist/index.html").readText().contains("Hello from AstraCode"))
        }finally{root.deleteRecursively()}
    }

}
