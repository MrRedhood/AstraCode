package com.astracode.app

import com.astracode.buildengine.BuildRuntime
import com.astracode.buildengine.BuildRuntimeArchitecture
import com.astracode.buildengine.BuildRuntimeRegistry
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * The ordinary Gradle build must use the same tool homes as the installer and
 * terminal. A visible installed platform is not a promise that a build works.
 * Explicit saved choices are never silently replaced by another compiler/SDK.
 */
internal data class ManualLocalGradleTools(val jdk: BuildRuntime?,val sdk:File?,val aapt2:File?,
    val environment:Map<String,String>)

/** Inspect the actual bounded launcher ELF, not the JDK's declared OS_ARCH.
 * ABI and linker checks reject known desktop binaries; they do not promise
 * that every library/CPU flag is compatible. Package-managed shell launchers
 * remain allowed with a known Android/private-package interpreter.
 */
private fun androidLocalLauncher(file:File,architecture:BuildRuntimeArchitecture,packages:File?):Boolean=runCatching{
    if(!file.isFile||!file.canExecute())return@runCatching false
    val canonical=file.canonicalFile
    RandomAccessFile(canonical,"r").use{ input->
        val length=input.length()
        val header=ByteArray(minOf(length,64L).toInt());input.readFully(header)
        fun byte(i:Int)=header[i].toInt() and 255
        if(header.size>=2&&byte(0)==35&&byte(1)==33){
            // Allow explicit authenticated native-package wrappers, never
            // automatically classify imported desktop JDK scripts as ready.
            val root=packages?:return@use false
            if(!canonical.path.startsWith(root.path+File.separator))return@use false
            input.seek(0)
            val first=ByteArray(minOf(length,256L).toInt());input.readFully(first)
            val line=String(first,Charsets.UTF_8).substringBefore('\n').removePrefix("#!").trim()
            val interpreter=line.substringBefore(' ').substringBefore('\t')
            if(interpreter=="/system/bin/sh"||interpreter=="/system/bin/bash")return@use true
            val target=File(interpreter)
            return@use target.isAbsolute&&target.canonicalFile.path.startsWith(root.path+File.separator)&&target.isFile&&target.canExecute()
        }
        if(header.size<52||byte(0)!=127||byte(1)!=69||byte(2)!=76||byte(3)!=70||
            byte(5)!=1||byte(6)!=1)return@use false
        val bits=when(byte(4)){1->32;2->64;else->return@use false}
        val expected=if(bits==64)64 else 52
        if(header.size<expected)return@use false
        val data=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        fun ushort(i:Int)=data.getShort(i).toInt() and 0xffff
        fun uint(i:Int)=data.getInt(i).toLong() and 0xffffffffL
        val observed=when(ushort(18) to bits){
            3 to 32->BuildRuntimeArchitecture.X86
            40 to 32->BuildRuntimeArchitecture.ARM32
            62 to 64->BuildRuntimeArchitecture.X86_64
            183 to 64->BuildRuntimeArchitecture.ARM64
            else->BuildRuntimeArchitecture.UNKNOWN
        }
        if(observed==BuildRuntimeArchitecture.UNKNOWN||observed!=architecture||
            ushort(16) !in 2..3||uint(20)!=1L||ushort(if(bits==64)52 else 40)!=expected)return@use false
        val phoff=if(bits==64)data.getLong(32)else uint(28)
        val phsize=ushort(if(bits==64)54 else 42)
        val phnum=ushort(if(bits==64)56 else 44)
        val minimumSegment=if(bits==64)56 else 32
        if(phsize !in minimumSegment..256||phnum !in 1..512||
            phoff<0L||phoff>length||phsize.toLong()*phnum>length-phoff)return@use false
        var interpreter:String?=null
        repeat(phnum){i->
            input.seek(phoff+phsize.toLong()*i)
            val segment=ByteArray(phsize);input.readFully(segment)
            val entry=ByteBuffer.wrap(segment).order(ByteOrder.LITTLE_ENDIAN)
            if(entry.getInt(0)!=3)return@repeat // PT_INTERP
            if(interpreter!=null)return@use false
            val offset=if(bits==64)entry.getLong(8)else (entry.getInt(4).toLong() and 0xffffffffL)
            val size=if(bits==64)entry.getLong(32)else (entry.getInt(16).toLong() and 0xffffffffL)
            if(size !in 2L..4096L||offset<0L||offset>length||size>length-offset)return@use false
            input.seek(offset);val raw=ByteArray(size.toInt());input.readFully(raw)
            if(raw.last()!=0.toByte()||raw.dropLast(1).any{it.toInt() !in 32..126})return@use false
            interpreter=String(raw,0,raw.size-1,Charsets.US_ASCII)
        }
        val linker=if(bits==64)"linker64"else"linker"
        // Static matching ELF is possible. A dynamic ELF must use Android's
        // loader, not the desktop SDK/JDK's glibc or musl interpreter.
        interpreter==null||interpreter=="/system/bin/$linker"||interpreter=="/apex/com.android.runtime/bin/$linker"
    }
}.getOrDefault(false)

internal fun resolveManualLocalGradleTools(
    filesDir:File,
    terminalHome:File,
    packageRoot:File?,
    settings:Map<String,String>,
    architecture:BuildRuntimeArchitecture,
    requiredSdk:Int?=null,
    androidNativeRequired:Boolean=System.getProperty("java.vm.name").orEmpty().equals("Dalvik",ignoreCase=true),
):ManualLocalGradleTools{
    val privateRoot=filesDir.canonicalFile
    val home=terminalHome.canonicalFile
    val packages=packageRoot?.canonicalFile
    val roots=listOfNotNull(privateRoot,packages)
    fun within(file:File,root:File):Boolean=file==root||file.path.startsWith(root.path+File.separator)
    fun configured(value:String,label:String):File{
        val raw=File(value)
        require(raw.isAbsolute){"Saved ${label} path must be absolute. Review local Toolchains."}
        val candidate=raw.canonicalFile
        require(roots.any{within(candidate,it)}){"Saved ${label} must be in AstraCode's private tool storage. Review local Toolchains."}
        return candidate
    }
    fun androidLauncher(file:File)=packages!=null&&roots.any{within(file.canonicalFile,it)}&&androidLocalLauncher(file,architecture,packages)
    fun usable(runtime:BuildRuntime)=runtime.isUsable&&File(runtime.home,"bin/javac").canExecute()&&roots.any{within(runtime.home,it)}&&
        (!androidNativeRequired||(androidLauncher(File(runtime.home,"bin/java"))&&androidLauncher(File(runtime.home,"bin/javac"))))
    fun exactJdk(path:File):BuildRuntime?{
        val candidate=path.canonicalFile
        return BuildRuntimeRegistry(candidate,architecture).discoverJdks()
            .firstOrNull{it.home==candidate&&usable(it)}
    }
    val explicitJdk=settings["jdk"].orEmpty().trim()
    val selectionFile=File(home,".astra-jdk")
    // A previous installer may have been interrupted. Read only the small exact
    // selection record; do not follow an arbitrary symlink into another workspace.
    val selectedJdk=if(explicitJdk.isEmpty()&&packages!=null&&Files.isRegularFile(selectionFile.toPath(),LinkOption.NOFOLLOW_LINKS)&&
        selectionFile.length() in 1..8&&selectionFile.canonicalFile==selectionFile.absoluteFile){
        val bytes=ByteArray(9)
        val count=Files.newInputStream(selectionFile.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
            var size=0
            while(size<bytes.size){val n=input.read(bytes,size,bytes.size-size);if(n<=0)break;size+=n}
            size
        }
        if(count in 1..8)String(bytes,0,count,Charsets.US_ASCII).trim().takeIf{it in setOf("17","21")}else null
    }else null
    val runtime=when{
        explicitJdk.isNotEmpty()->requireNotNull(exactJdk(configured(explicitJdk,"JDK"))){
            if(androidNativeRequired)"Saved JDK is unavailable or incompatible with this Android runtime/CPU. For native JDKs use the Direct Release Toolchains."
            else "Saved JDK is unavailable or incompatible with this CPU. Review local Toolchains."
        }
        selectedJdk!=null->requireNotNull(exactJdk(File(requireNotNull(packages),"lib/jvm/java-${selectedJdk}-openjdk"))){
            if(androidNativeRequired)"Selected JDK ${selectedJdk} is unavailable or incompatible with this runtime. Choose an installed Android-native JDK in Toolchains."
            else "Selected JDK ${selectedJdk} is unavailable or incompatible. Choose an installed JDK in Toolchains."
        }
        else->BuildRuntimeRegistry(File(privateRoot,"runtimes/jdks"),architecture).discoverJdks().firstOrNull(::usable)
            ?:packages?.let{root->BuildRuntimeRegistry(File(root,"lib/jvm"),architecture).discoverJdks()
                .filter(::usable).maxWithOrNull(compareBy<BuildRuntime>{it.version.substringBefore('.').toIntOrNull()?:-1}.thenBy{it.version})}
    }
    fun sdkHome(path:File,requestedPlatform:Int?):File?{
        val candidate=path.canonicalFile
        if(!candidate.isDirectory||roots.none{within(candidate,it)})return null
        val platforms=File(candidate,"platforms").canonicalFile
        if(!within(platforms,candidate)||!platforms.isDirectory)return null
        val usablePlatform=platforms.listFiles().orEmpty().any{folder->
            if(!folder.name.matches(Regex("android-[0-9]{2,3}"))||
                (requestedPlatform!=null&&folder.name!="android-$requestedPlatform"))false else{
                val jar=File(folder,"android.jar")
                jar.isFile&&jar.length()>0&&within(jar.canonicalFile,candidate)
            }
        }
        return candidate.takeIf{usablePlatform}
    }
    val explicitSdk=settings["sdk"].orEmpty().trim()
    val sdk=if(explicitSdk.isNotEmpty())
        requireNotNull(sdkHome(configured(explicitSdk,"Android SDK"),requiredSdk)){
            "Saved Android SDK has no readable "+(requiredSdk?.let{"API $it"}?:"installed")+" platform. Review local Toolchains."
        }
    else {
        val candidates=listOfNotNull(File(home,"android-sdk"),File(privateRoot,"runtimes/android-sdk"),packages?.let{File(it,"opt/android-sdk")})
        candidates.firstNotNullOfOrNull{sdkHome(it,requiredSdk)}
            ?:requiredSdk?.let{candidates.firstNotNullOfOrNull{sdkHome(it,null)}}
    }
    val aapt2=packages?.let{root->File(root,"bin/aapt2").takeIf{it.isFile&&it.canExecute()&&within(it.canonicalFile,root)&&(!androidNativeRequired||androidLauncher(it))}}
    val environment=buildMap{
        sdk?.let{put("ANDROID_HOME",it.path);put("ANDROID_SDK_ROOT",it.path)}
        if(packages!=null&&File(packages,"bin/bash").canExecute()){
            val core=File(privateRoot,"terminal/usr")
            put("PREFIX",packages.path)
            put("PATH",listOfNotNull(runtime?.let{File(it.home,"bin").path},File(packages,"bin").path,
                File(core,"bin").path,"/system/bin","/system/xbin").joinToString(":"))
            put("HOME",home.path)
            put("GRADLE_USER_HOME",File(home,".gradle").path)
            put("TMPDIR",File(packages,"tmp").path)
            put("LD_LIBRARY_PATH",File(packages,"lib").path+":"+File(core,"lib").path)
        }
    }
    return ManualLocalGradleTools(runtime,sdk,aapt2,environment)
}

/** Read a small ordinary single-app build file only; Gradle still decides dynamic/plugin DSL values. */
internal fun manualLiteralCompileSdk(workspace:File):Int?=runCatching{
    val root=workspace.canonicalFile
    val files=listOf(File(root,"app/build.gradle.kts"),File(root,"app/build.gradle"))
        .filter{Files.isRegularFile(it.toPath(),LinkOption.NOFOLLOW_LINKS)&&it.canonicalFile==it.absoluteFile}
    val file=files.singleOrNull()?:return@runCatching null
    if(file.length() !in 1..128L*1024)return@runCatching null
    val bytes=ByteArray(128*1024+1)
    val count=Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        var size=0
        while(size<bytes.size){val n=input.read(bytes,size,bytes.size-size);if(n<=0)break;size+=n}
        size
    }
    if(count>128*1024)null else pocketSdkVersion(String(bytes,0,count,Charsets.UTF_8))
}.getOrNull()

internal fun manualGradleCommand(shell:File,tasks:List<String>,tools:ManualLocalGradleTools):List<String> =
    listOf(shell.absolutePath,"./gradlew","--no-daemon","--stacktrace")+
        listOfNotNull(tools.aapt2?.let{"-Pandroid.aapt2FromMavenOverride="+it.path})+tasks
