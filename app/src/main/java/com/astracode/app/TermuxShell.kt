package com.astracode.app

import android.content.Context
import android.os.Build
import android.system.Os
import com.astracode.terminal.TerminalCommandRunner
import java.io.File

/** Standard keeps executables in the signed APK. Direct can additionally install authenticated native packages. */
internal class TermuxShell private constructor(val prefix: File, val home: File, val tmp: File, val archive: String, val abi: String) {
    val developer get() = archive.isNotEmpty()
    val bash = File(prefix,"bin/bash").absolutePath
    val init = File(prefix,"astracode.bash").absolutePath
    fun environment(workspace: File) = mapOf(
        "ASTRA_APK" to archive, "ASTRA_ABI" to abi, "ASTRA_CORE" to prefix.path,
        "HOME" to home.path, "PREFIX" to prefix.path, "PROJECT" to workspace.canonicalPath,
        "PATH" to "$prefix/bin:/system/bin:/system/xbin", "TMPDIR" to tmp.path,
        "LD_LIBRARY_PATH" to "$prefix/lib", "BASH_ENV" to init,
        "TERM" to "xterm-256color", "TERMINFO" to "$prefix/terminfo",
        "LANG" to "en_US.UTF-8", "SHELL" to bash, "ANDROID_ROOT" to "/system",
        "ANDROID_DATA" to "/data", "CURL_CA_BUNDLE" to "$prefix/cert.pem"
    )
    fun runner(root: File) = TerminalCommandRunner(root, shellOverride = bash, maximumTimeoutMillis = 900_000L, shellEnvironment = environment(root))
    fun catalog() = File(prefix,"catalog").list().orEmpty().sorted()
    // BundledTools toggles APK symlinks only; don't conflate them with APT packages.
    fun installed(name: String) = File(prefix,"bin/$name").canExecute()
    private fun directPackageRoot():File?=if(developer)File("/data/data/com.astracode/tx/usr")else null
    fun availableExecutable(name:String)=resolveTerminalExecutable(prefix,directPackageRoot(),home,name)
    fun profileExecutable(profile:TerminalShellProfile)=resolveTerminalShell(prefix,directPackageRoot(),home,profile)
    fun interactiveLaunch(profile:TerminalShellProfile)=terminalShellLaunch(prefix,directPackageRoot(),home,File(init),profile)

    companion object {
        private var current: TermuxShell? = null
        @Synchronized fun get(context: Context): TermuxShell {
            current?.let { return it }
            val native = File(context.applicationInfo.nativeLibraryDir)
            val files = native.list()?.toSet().orEmpty()
            val abi = Build.SUPPORTED_ABIS.firstOrNull { abi ->
                val arch = mapOf("arm64-v8a" to "aarch64","armeabi-v7a" to "arm","x86" to "i686","x86_64" to "x86_64")[abi]
                "libastra_${arch}_0.so" in files
            } ?: error("Termux tools missing for this CPU")
            val root = File(context.filesDir,"terminal")
            val prefix = File(root,"usr")
            val home = File(root,"home")
            val tmp = File(root,"tmp")
            listOf(home,tmp,File(prefix,"catalog"),File(prefix,"bin"),File(prefix,"lib")).forEach {
                check(it.isDirectory || it.mkdirs())
            }
            val assets = context.assets
            fun copy(src: String, dest: String) {
                val target = File(prefix,dest)
                target.parentFile!!.mkdirs()
                assets.open(src).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
            fun link(src: File, dst: File) {
                val temp = File(dst.parentFile, ".link")
                temp.delete()
                Os.symlink(src.path,temp.path)
                Os.rename(temp.path,dst.path)
            }
            val index = assets.open("shell/$abi/index").bufferedReader().use { it.readLines() }
            val known = File(prefix,"catalog").list().orEmpty().toSet()
            val tools = mutableSetOf<String>()
            index.forEach { line ->
                val (path, binary) = line.split(' ')
                val source = File(native,binary)
                check(source.isFile) { "Missing bundled library $binary" }
                if (path.startsWith("lib/")) link(source,File(prefix,path))
                else {
                    val name = path.substringAfter('/')
                    tools += name
                    val entry = File(prefix,"catalog/$name")
                    link(source,entry)
                    if (name !in known || name in setOf("bash","sh")) link(entry,File(prefix,path))
                }
            }
            (known - tools).forEach { File(prefix,"catalog/$it").delete(); File(prefix,"bin/$it").delete() }
            copy("astracode.bash","astracode.bash")
            val data = assets.list("shell/$abi").orEmpty()
            if ("xterm-256color" in data) copy("shell/$abi/xterm-256color","terminfo/x/xterm-256color")
            if ("cert.pem" in data) copy("shell/$abi/cert.pem","cert.pem")
            // Android 10+ applies the execute-from-writable-data restriction to
            // apps targeting API 29+. Never present native package acquisition
            // as supported merely because an archive exists in such a build.
            val archive = if ("usr.tgz" in data && context.applicationInfo.targetSdkVersion < 29 &&
                context.packageName == "com.astracode" &&
                runCatching { java.nio.file.Files.isSameFile(context.dataDir.toPath(), File("/data/data/com.astracode").toPath()) }.getOrDefault(false))
                context.applicationInfo.sourceDir else ""
            return TermuxShell(prefix,home,tmp,archive,abi).also { current = it }
        }
    }
}
