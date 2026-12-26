package com.astracode.app

import com.astracode.buildengine.BuildExecutionProfile
import com.astracode.buildengine.BuildProcessRunner
import com.astracode.buildengine.BuildRuntimeArchitecture
import com.astracode.buildengine.BuildTaskKind
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    private fun fixtureElf64(file:File,machine:Int,interpreter:String){
        // Binary identity metadata, not executable machine instructions. The
        // resolver must not launch these fixtures while selecting a tool.
        val raw=(interpreter+"\u0000").toByteArray(Charsets.US_ASCII)
        val header=ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        header.put(0,0x7f.toByte());header.put(1,69.toByte());header.put(2,76.toByte());header.put(3,70.toByte())
        header.put(4,2.toByte());header.put(5,1.toByte());header.put(6,1.toByte())
        header.putShort(16,3.toShort());header.putShort(18,machine.toShort());header.putInt(20,1)
        header.putLong(32,64L);header.putShort(52,64.toShort());header.putShort(54,56.toShort());header.putShort(56,1.toShort())
        val segment=ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        segment.putInt(0,3);segment.putLong(8,120L);segment.putLong(32,raw.size.toLong())
        file.parentFile!!.mkdirs()
        file.writeBytes(header.array()+segment.array()+raw)
        assertTrue(file.setExecutable(true))
    }

    @Test fun androidResolverRejectsSameCpuDesktopJdkAndKeepsVerifiedNativeSelection(){
        val root=Files.createTempDirectory("astra-android-native-jdk").toFile().canonicalFile
        try{
            val files=File(root,"files").apply{mkdirs()}
            val home=File(files,"terminal/home").apply{mkdirs()}
            val packages=File(root,"tx/usr")
            val legacy=jdk(File(files,"runtimes/jdks/desktop-linux"),21)
            val native=jdk(File(packages,"lib/jvm/java-17-openjdk"),17)
            for(name in listOf("java","javac")){
                fixtureElf64(File(legacy,"bin/$name"),62,"/lib64/ld-linux-x86-64.so.2")
                fixtureElf64(File(native,"bin/$name"),62,"/system/bin/linker64")
            }
            val aapt=File(packages,"bin/aapt2")
            fixtureElf64(aapt,62,"/lib64/ld-linux-x86-64.so.2")
            val installed=sdk(File(home,"android-sdk"))
            val arch=BuildRuntimeArchitecture.X86_64
            // Host path remains unchanged: the old registry's matching-CPU
            // check would pick desktop Linux Java before authenticated native Java.
            assertEquals(legacy,resolveManualLocalGradleTools(files,home,packages,emptyMap(),arch,
                androidNativeRequired=false).jdk!!.home)
            val tools=resolveManualLocalGradleTools(files,home,packages,emptyMap(),arch,androidNativeRequired=true)
            assertEquals(native,tools.jdk!!.home)
            assertEquals(installed,tools.sdk)
            assertNull(tools.aapt2)
            fixtureElf64(aapt,62,"/system/bin/linker64")
            assertEquals(aapt,resolveManualLocalGradleTools(files,home,packages,emptyMap(),arch,
                androidNativeRequired=true).aapt2)
            assertThrows(IllegalArgumentException::class.java){
                resolveManualLocalGradleTools(files,home,packages,mapOf("jdk" to legacy.path),arch,
                    androidNativeRequired=true)
            }
            val standard=resolveManualLocalGradleTools(files,home,null,emptyMap(),arch,androidNativeRequired=true)
            assertNull(standard.jdk) // target 29+ cannot execute downloaded writable native binaries.
            assertEquals(installed,standard.sdk) // verified SDK archive data is a separate capability.
            fixtureElf64(File(native,"bin/javac"),183,"/system/bin/linker64")
            assertNull(resolveManualLocalGradleTools(files,home,packages,emptyMap(),arch,
                androidNativeRequired=true).jdk)
            // Do not accept a launcher symlink redirect outside both private roots.
            val outside=File(root,"external-java");fixtureElf64(outside,62,"/system/bin/linker64")
            File(native,"bin/java").delete()
            Files.createSymbolicLink(File(native,"bin/java").toPath(),outside.toPath())
            fixtureElf64(File(native,"bin/javac"),62,"/system/bin/linker64")
            assertNull(resolveManualLocalGradleTools(files,home,packages,emptyMap(),arch,
                androidNativeRequired=true).jdk)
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

