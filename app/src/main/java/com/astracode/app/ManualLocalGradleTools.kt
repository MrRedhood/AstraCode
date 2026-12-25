package com.astracode.app

import com.astracode.buildengine.BuildRuntime
import com.astracode.buildengine.BuildRuntimeArchitecture
import com.astracode.buildengine.BuildRuntimeRegistry
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * The ordinary Gradle build must use the same tool homes as the installer and
 * terminal. A visible installed platform is not a promise that a build works.
 * Explicit saved choices are never silently replaced by another compiler/SDK.
 */
internal data class ManualLocalGradleTools(val jdk: BuildRuntime?,val sdk:File?,val aapt2:File?,
    val environment:Map<String,String>)

internal fun resolveManualLocalGradleTools(
    filesDir:File,
    terminalHome:File,
    packageRoot:File?,
    settings:Map<String,String>,
    architecture:BuildRuntimeArchitecture,
    requiredSdk:Int?=null,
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
    fun usable(runtime:BuildRuntime)=runtime.isUsable&&File(runtime.home,"bin/javac").canExecute()&&roots.any{within(runtime.home,it)}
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
            "Saved JDK is unavailable or incompatible with this CPU. Review local Toolchains."
        }
        selectedJdk!=null->requireNotNull(exactJdk(File(requireNotNull(packages),"lib/jvm/java-${selectedJdk}-openjdk"))){
            "Selected JDK ${selectedJdk} is unavailable or incompatible. Choose an installed JDK in Toolchains."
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
    val aapt2=packages?.let{root->File(root,"bin/aapt2").takeIf{it.isFile&&it.canExecute()&&within(it.canonicalFile,root)}}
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
