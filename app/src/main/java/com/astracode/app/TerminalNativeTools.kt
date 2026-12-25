package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Presence is observed from managed storage, not a claim that every invocation works. */
internal enum class TerminalToolSource(val label:String,val available:Boolean=true){
    BUILTIN("Available · Bash builtin"),
    APP_COMMAND("Available · AstraCode command"),
    BUNDLED("Available · APK bundle"),
    DIRECT("Available · native package"),
    SYSTEM("Available · Android system"),
    MISSING("Missing",false),
}

internal data class TerminalExecutable(val file:File,val source:TerminalToolSource)
internal data class TerminalShellLaunch(val program:File,val arguments:List<String>,val selected:TerminalExecutable)

/** The native prefix is supplied only by a compatible Direct Release runtime.
 * Optional executables may not resolve outside that exact package root; bundled
 * tools deliberately use APK-owned symlinks and have a separate lookup.
 */
internal fun terminalNativeRoot(packageRoot:File?):File?=runCatching{
    val path=packageRoot?:return@runCatching null
    // Android may alias /data/data at an ancestor; the managed tx/usr and tx
    // entries themselves must be ordinary directories, not redirected roots.
    if(Files.isSymbolicLink(path.toPath())||Files.isSymbolicLink(path.parentFile!!.toPath()))return@runCatching null
    path.canonicalFile.takeIf{root->
        root.isDirectory&&terminalNativeExecutable(root,"bin/apt-get")!=null&&terminalNativeExecutable(root,"bin/bash")!=null
    }
}.getOrNull()

private fun terminalNativeExecutable(root:File,path:String):File?=runCatching{
    val candidate=File(root,path)
    val resolved=candidate.canonicalFile
    candidate.takeIf{it.isFile&&it.canExecute()&&resolved.path.startsWith(root.path+File.separator)}
}.getOrNull()

private fun terminalSelectedJdk(root:File,home:File):File?{
    // Match the real direct Bash startup: explicit installed 17/21 first,
    // otherwise its supported default order. Bounded selection reads only.
    val marker=File(home.canonicalFile,".astra-jdk")
    val preference=runCatching{
        if(!Files.isRegularFile(marker.toPath(),LinkOption.NOFOLLOW_LINKS)||marker.length() !in 1..8||
            marker.canonicalFile!=marker.absoluteFile)return@runCatching null
        val bytes=ByteArray(9)
        val count=Files.newInputStream(marker.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
            var total=0
            while(total<bytes.size){val n=input.read(bytes,total,bytes.size-total);if(n<=0)break;total+=n}
            total
        }
        if(count in 1..8)String(bytes,0,count,Charsets.US_ASCII).trim().takeIf{it in setOf("17","21")} else null
    }.getOrNull()
    return (listOfNotNull(preference)+listOf("21","17","25")).distinct()
        .firstNotNullOfOrNull{version->
            val relative="lib/jvm/java-$version-openjdk/bin"
            terminalNativeExecutable(root,"$relative/javac")?.let{File(root,relative)}
        }
}

private fun terminalBundledExecutable(prefix:File,name:String):TerminalExecutable?=
    File(prefix,"bin/$name").takeIf{it.isFile&&it.canExecute()}?.let{TerminalExecutable(it,TerminalToolSource.BUNDLED)}

internal fun resolveTerminalExecutable(prefix:File,packageRoot:File?,home:File,name:String):TerminalExecutable?{
    require(name.matches(Regex("[A-Za-z][A-Za-z0-9_.+-]{0,63}")))
    val native=terminalNativeRoot(packageRoot)
    if(native!=null){
        terminalSelectedJdk(native,home)?.let{jdk->
            terminalNativeExecutable(native,jdk.relativeTo(native).invariantSeparatorsPath+"/"+name)
                ?.let{return TerminalExecutable(it,TerminalToolSource.DIRECT)}
        }
        terminalNativeExecutable(native,"bin/$name")?.let{return TerminalExecutable(it,TerminalToolSource.DIRECT)}
    }
    return terminalBundledExecutable(prefix,name)
}

internal fun resolveTerminalShell(prefix:File,packageRoot:File?,home:File,profile:TerminalShellProfile):TerminalExecutable?=
    if(profile in setOf(TerminalShellProfile.BASH,TerminalShellProfile.SH))terminalBundledExecutable(prefix,profile.tool)
    else resolveTerminalExecutable(prefix,packageRoot,home,profile.tool)

/** Keep the signed bundled Bash bootstrap in charge of runtime environment setup.
 * Alternate shells then replace that process with an exact argv; never interpolate
 * a command name or path in shell source, and never source user shell configs.
 */
internal fun terminalShellLaunch(prefix:File,packageRoot:File?,home:File,init:File,profile:TerminalShellProfile):TerminalShellLaunch?{
    val launcher=terminalBundledExecutable(prefix,"bash")?:return null
    val selected=resolveTerminalShell(prefix,packageRoot,home,profile)?:return null
    if(profile==TerminalShellProfile.BASH)
        return TerminalShellLaunch(launcher.file,listOf("bash","--noprofile","--rcfile",init.absolutePath,"-i"),selected)
    val options=when(profile){
        TerminalShellProfile.SH->listOf("-i")
        TerminalShellProfile.ZSH->listOf("-f","-i")
        TerminalShellProfile.FISH->listOf("--no-config","-i")
        TerminalShellProfile.BASH->error("Already handled")
    }
    return TerminalShellLaunch(launcher.file,listOf("bash","--noprofile","-c",
        "export SHELL=\"\$1\"; exec \"\$@\"", "astracode-shell",selected.file.absolutePath)+options,selected)
}
