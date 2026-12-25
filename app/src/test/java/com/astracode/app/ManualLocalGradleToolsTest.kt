package com.astracode.app

import com.astracode.buildengine.BuildExecutionProfile
import com.astracode.buildengine.BuildProcessRunner
import com.astracode.buildengine.BuildRuntimeArchitecture
import com.astracode.buildengine.BuildTaskKind
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ManualLocalGradleToolsTest{
    private fun fakeExecutable(file:File){
        file.parentFile!!.mkdirs()
        file.writeText("#!/bin/sh\nexit 0\n")
        assertTrue(file.setExecutable(true))
    }
    private fun jdk(directory:File,version:Int,arch:String="x86_64"):File{
        fakeExecutable(File(directory,"bin/java"))
        fakeExecutable(File(directory,"bin/javac"))
        File(directory,"release").writeText("JAVA_VERSION=\"$version.0.8\"\nOS_ARCH=\"$arch\"\n")
        return directory.canonicalFile
    }
    private fun sdk(directory:File,platform:Int=36):File{
        File(directory,"platforms/android-$platform/android.jar").apply{parentFile!!.mkdirs();writeText("platform fixture")}
        return directory.canonicalFile
    }

    @Test fun ordinaryBuildFindsInstalledHomeSdkAndHonorsSelectedJdk(){
        val root=Files.createTempDirectory("astra-manual-native").toFile().canonicalFile
        try{
            val files=File(root,"files").apply{mkdirs()}
            val home=File(files,"terminal/home").apply{mkdirs()}
            val packages=File(root,"tx/usr")
            val java17=jdk(File(packages,"lib/jvm/java-17-openjdk"),17)
            val java21=jdk(File(packages,"lib/jvm/java-21-openjdk"),21)
            jdk(File(packages,"lib/jvm/java-25-openjdk"),25,"aarch64")
            fakeExecutable(File(packages,"bin/bash"))
            fakeExecutable(File(packages,"bin/aapt2"))
            File(home,".astra-jdk").writeText("17\n")
            val installed=sdk(File(home,"android-sdk"))
            sdk(File(packages,"opt/android-sdk"),35)
            File(files,"runtimes/android-sdk").mkdirs() // Empty legacy directory must not shadow installation.
            val tools=resolveManualLocalGradleTools(files,home,packages,emptyMap(),BuildRuntimeArchitecture.X86_64)
            assertEquals(java17,tools.jdk!!.home)
            assertEquals(installed,tools.sdk)
            assertEquals(installed.path,tools.environment["ANDROID_HOME"])
            assertEquals(installed.path,tools.environment["ANDROID_SDK_ROOT"])
            assertEquals(File(home,".gradle").path,tools.environment["GRADLE_USER_HOME"])
            assertEquals(File(packages,"bin/aapt2"),tools.aapt2)
            // Known compileSdk must prefer a matching installed platform when SDK roots differ.
            assertEquals(File(packages,"opt/android-sdk"),resolveManualLocalGradleTools(files,home,packages,
                emptyMap(),BuildRuntimeArchitecture.X86_64,35).sdk)
            assertThrows(IllegalArgumentException::class.java){
                resolveManualLocalGradleTools(files,home,packages,mapOf("sdk" to installed.path),BuildRuntimeArchitecture.X86_64,35)
            }
            // Exact saved per-project choice wins over the shared installed JDK marker.
            val selected=resolveManualLocalGradleTools(files,home,packages,
                mapOf("jdk" to java21.path,"sdk" to File(packages,"opt/android-sdk").path),BuildRuntimeArchitecture.X86_64)
            assertEquals(java21,selected.jdk!!.home)
            assertEquals(File(packages,"opt/android-sdk"),selected.sdk)
            assertThrows(IllegalArgumentException::class.java){
                resolveManualLocalGradleTools(files,home,packages,mapOf("jdk" to File(packages,"lib/jvm/java-25-openjdk").path),
                    BuildRuntimeArchitecture.X86_64)
            }
            assertThrows(IllegalArgumentException::class.java){
                resolveManualLocalGradleTools(files,home,packages,mapOf("sdk" to File(files,"runtimes/android-sdk").path),
                    BuildRuntimeArchitecture.X86_64)
            }
            // Exercise the same ordinary Gradle command and process profile, with a local
            // test wrapper that records the actual resolved argv/environment, not a Gradle build.
            val project=File(root,"project").apply{mkdirs()}
            File(project,"app/build.gradle.kts").apply{parentFile!!.mkdirs();writeText("android {\n compileSdk = 36\n}\n")}
            assertEquals(36,manualLiteralCompileSdk(project))
            val d='$'
            File(project,"gradlew").writeText("""set -eu
printf 'SDK:%s\nJDK:%s\nARG:%s\n' "$d{ANDROID_HOME}" "$d{JAVA_HOME}" "$d{3}"
""")
            val args=manualGradleCommand(File("/bin/sh"),listOf("assembleDebug"),tools)
            val result=BuildProcessRunner().run(BuildExecutionProfile("fixture",BuildTaskKind.BUILD,project,project,args,
                tools.environment,java17,timeoutMillis=10_000))
            assertTrue(result.output,result.succeeded)
            assertTrue(result.output.contains("SDK:"+installed.path))
            assertTrue(result.output.contains("JDK:"+java17.path))
            assertTrue(result.output.contains("ARG:-Pandroid.aapt2FromMavenOverride="+File(packages,"bin/aapt2").path))
        }finally{root.deleteRecursively()}
    }

    @Test fun standardBuildUsesPrivateInstalledSdkWithoutDirectBinaryOverride(){
        val root=Files.createTempDirectory("astra-manual-standard").toFile().canonicalFile
        try{
            val home=File(root,"terminal/home").apply{mkdirs()}
            val java=jdk(File(root,"runtimes/jdks/compatible"),17)
            val installed=sdk(File(home,"android-sdk"))
            val tools=resolveManualLocalGradleTools(root,home,null,emptyMap(),BuildRuntimeArchitecture.X86_64)
            assertEquals(java,tools.jdk!!.home)
            assertEquals(installed,tools.sdk)
            assertNull(tools.aapt2)
            assertFalse(tools.environment.containsKey("PREFIX"))
            assertFalse(manualGradleCommand(File("/bin/sh"),listOf("assembleDebug"),tools).any{"aapt2FromMavenOverride" in it})
            // Legacy private imported SDK is still supported.
            installed.deleteRecursively()
            val legacy=sdk(File(root,"runtimes/android-sdk"))
            assertEquals(legacy,resolveManualLocalGradleTools(root,home,null,emptyMap(),BuildRuntimeArchitecture.X86_64).sdk)
        }finally{root.deleteRecursively()}
    }

    @Test fun setupJdkSelectionUsesVerifiedAtomicSelector(){
        for(version in listOf(17,21)){
            val command=environments.getValue("Select JDK $version")
            assertTrue(command.startsWith("pkg install -y openjdk-$version && ("))
            assertTrue(command.contains(selectInstalledJdkScript(version)))
            assertFalse(command.contains("echo $version >"))
        }
    }
}

