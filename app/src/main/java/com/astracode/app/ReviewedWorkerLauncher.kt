package com.astracode.app

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The terminal runner deliberately limits argv scripts to 8 KiB. Keep the fully reviewed
 * dispatch in a fresh private scratch file instead, and verify it again inside the shell.
 * Never use this for model-provided or imported unreviewed scripts. */
internal fun reviewedWorkerLauncher(root:File,scratch:File,script:String):String{
    require(root.canonicalFile==root.absoluteFile&&root.isDirectory)
    require(scratch.canonicalFile==scratch.absoluteFile&&scratch.isDirectory&&!scratch.toPath().startsWith(root.toPath()))
    val bytes=script.toByteArray(Charsets.UTF_8)
    require(bytes.size in 1..400000)
    val file=Files.createTempFile(scratch.toPath(),".dispatch-",".sh")
    require(file.toFile().canonicalFile==file.toFile().absoluteFile)
    Files.newOutputStream(file,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS).use{it.write(bytes)}
    val hash=cacheDigest(bytes.inputStream())
    val quoted=shellQuote(file.toString());val cwd=shellQuote(root.absolutePath);val d='$'
    return """set -eu
test ! -L $quoted
test -f $quoted
test "${d}(sha256sum -- $quoted | cut -d ' ' -f 1)" = $hash
cd -- $cwd
test "${d}(pwd -P)" = $cwd
exec bash $quoted""".also{require(it.length<=8192)}
}
internal suspend fun DevelopmentRun.dispatchReviewedWorkerScript(root:File,scratch:File,script:String):ToolOutcome{
    require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
    check(!dirty()&&!pending)
    val launch=withContext(Dispatchers.IO){reviewedWorkerLauncher(root,scratch,script)}
    require(ChatTool.READ in enabled()&&ChatTool.TERMINAL in enabled())
    return commandOnline(launch,privateOutput=true)
}
