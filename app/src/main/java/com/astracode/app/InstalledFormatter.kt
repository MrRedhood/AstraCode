package com.astracode.app

import android.content.Context
import android.content.SharedPreferences
import com.astracode.app.storage.EncryptedProjectBackup
import com.astracode.app.storage.WorkspaceSafety
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val installedFormatterSlot="offline-installed-formatter-v1"
internal data class InstalledFormatter(val tool:String,val path:String,val sha:String){
    fun encode():Map<String,String>{
        WorkspaceSafety.validatePath(path)
        require(tool in setOf("shfmt","gofmt")&&sha.matches(Regex("[a-f0-9]{64}")))
        require(path.length<=512&&isAiWorkspaceTextFile(path)&&!EncryptedProjectBackup.sensitiveBackupPath(path))
        require(if(tool=="shfmt")path.endsWith(".sh")||path.endsWith(".bash") else path.endsWith(".go"))
        return mapOf("tool" to tool,"path" to path,"sha" to sha)
    }
    fun argv(input:File):List<String> = if(tool=="shfmt")listOf("-i","2","-ln","bash",input.absolutePath)else listOf(input.absolutePath)
    companion object{
        fun decode(raw:Map<String,String>):InstalledFormatter?{
            if(raw.isEmpty())return null
            require(raw.keys==setOf("tool","path","sha"))
            return InstalledFormatter(raw.getValue("tool"),raw.getValue("path"),raw.getValue("sha")).also{it.encode()}
        }
    }
}
internal fun installedFormatterAllowed(prefs:SharedPreferences,workspace:String)=
    !prefs.getBoolean("chat-plan-$workspace",false)&&
    availableTools(prefs,workspace,ChatTool.entries.filter{it!=ChatTool.INSTALL}).let{ChatTool.READ in it&&ChatTool.TERMINAL in it}&&
    ChatPermissions.read(prefs,workspace).automatic(ChatTool.TERMINAL)

internal fun installedFormatterBinary(context:Context,tool:String):Pair<File,String>{
    require(tool in setOf("shfmt","gofmt"))
    val shell=TermuxShell.get(context)
    val binary=File(shell.prefix,"bin/$tool").canonicalFile
    val prefix=shell.prefix.canonicalFile.toPath()
    val native=File(context.applicationInfo.nativeLibraryDir).canonicalFile.toPath()
    require((binary.toPath().startsWith(prefix)||binary.toPath().startsWith(native))&&binary.isFile&&binary.canExecute()&&binary.length() in 4..64L*1024*1024){"Compatible local native formatter not installed."}
    val hash=MessageDigest.getInstance("SHA-256")
    Files.newInputStream(binary.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        val magic=ByteArray(4);java.io.DataInputStream(input).readFully(magic)
        require(magic.contentEquals(byteArrayOf(127,69,76,70))){"Only native executable (ELF) formatters are supported; scripts are refused."}
        hash.update(magic)
        var total=4L
        val buffer=ByteArray(65536)
        while(true){val n=input.read(buffer);if(n<0)break;require(n>0);total+=n;require(total<=64L*1024*1024);hash.update(buffer,0,n)}
        require(total==binary.length())
    }
    return binary to hash.digest().joinToString(""){"%02x".format(it)}
}
private fun strictFormatterText(bytes:ByteArray):String=Charsets.UTF_8.newDecoder()
    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
private fun formatterSavedSource(root:File,path:String):String?{
    val file=File(root,path)
    if(!file.isFile||file.canonicalFile!=file.absoluteFile||!file.toPath().startsWith(root.toPath())||file.length()>524288)return null
    return Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        val bytes=ByteArray(file.length().toInt());java.io.DataInputStream(input).readFully(bytes)
        require(input.read()==-1);try{strictFormatterText(bytes)}finally{bytes.fill(0)}
    }
}
internal class InstalledFormatterStale:IOException("Saved file changed during local formatting; reopen before saving.")

/** Only exact pre-reviewed fixed native formatter + exact path. Temp input,
 * direct argv, isolated cwd and minimal environment; no shell, plugin,
 * arbitrary command, install or model request. Native code is trusted and
 * not an Android security sandbox. Failed/unavailable tools leave draft intact. */
internal fun installedOfflineFormatOnSave(context:Context,prefs:SharedPreferences,workspace:String,path:String,
    saved:String,draft:String,active:()->Unit={}):String{
    if(draft.length>262144||draft==saved||draft!=cleaned(draft)||!installedFormatterAllowed(prefs,workspace))return draft
    val records=ProjectRecords(context,workspace)
    val config=try{InstalledFormatter.decode(records.read(installedFormatterSlot))}catch(_:Exception){null}?:return draft
    if(config.path!=path)return draft
    val root=try{scheduledAuditRoot(context,workspace)}catch(_:Exception){return draft}
    val encoded=draft.toByteArray(Charsets.UTF_8)
    if(encoded.size>524288||!wellFormedProtectedText(draft)||EncryptedProjectBackup.sensitiveBackupBytes(path,encoded)){encoded.fill(0);return draft}
    val initial=try{formatterSavedSource(root,path)}catch(_:Exception){null}
    if(initial!=saved){encoded.fill(0);return draft}
    var stage:File?=null
    var process:Process?=null
    try{
        active()
        val binary=installedFormatterBinary(context,config.tool)
        if(binary.second!=config.sha)return draft
        val temp=Files.createTempDirectory(context.cacheDir.toPath(),"astra-formatter-").toFile().canonicalFile
        stage=temp
        val input=File(temp,if(config.tool=="shfmt")"source.sh" else "source.go")
        val out=File(temp,"output")
        val err=File(temp,"error")
        Files.newOutputStream(input.toPath(),StandardOpenOption.CREATE_NEW).use{it.write(encoded)}
        val shell=TermuxShell.get(context)
        val builder=ProcessBuilder(listOf(binary.first.absolutePath)+config.argv(input)).directory(temp)
        builder.environment().apply{
            clear();put("HOME",temp.path);put("TMPDIR",temp.path);put("XDG_CONFIG_HOME",temp.path)
            put("PATH","/system/bin");put("LANG","C");put("LD_LIBRARY_PATH",File(shell.prefix,"lib").path)
            put("ANDROID_ROOT","/system");put("ANDROID_DATA","/data")
        }
        if(!installedFormatterAllowed(prefs,workspace)||InstalledFormatter.decode(records.read(installedFormatterSlot))!=config)return draft
        val running=builder.redirectOutput(out).redirectError(err).start()
        process=running
        running.outputStream.close()
        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4)
        while(!running.waitFor(50,TimeUnit.MILLISECONDS)){
            active()
            if(System.nanoTime()>=deadline||out.length()>524288||err.length()>65536||
                !installedFormatterAllowed(prefs,workspace)){running.destroyForcibly();return draft}
        }
        active()
        if(running.exitValue()!=0||out.length() !in 1..524288||err.length()>65536||
            !installedFormatterAllowed(prefs,workspace)||InstalledFormatter.decode(records.read(installedFormatterSlot))!=config||
            installedFormatterBinary(context,config.tool)!=binary)return draft
        if(formatterSavedSource(root,path)!=saved)throw InstalledFormatterStale()
        require(out.isFile&&out.canonicalFile==out.absoluteFile)
        val result=strictFormatterText(out.readBytes())
        if(result!=cleaned(result)||EncryptedProjectBackup.sensitiveBackupBytes(path,result.toByteArray(Charsets.UTF_8)))return draft
        return result
    }catch(e:kotlinx.coroutines.CancellationException){throw e}
    catch(e:InstalledFormatterStale){throw e}
    catch(_:Exception){return draft}
    finally{
        encoded.fill(0)
        if(process?.isAlive==true)process?.destroyForcibly()
        stage?.let{eraseCanvasPreview(it)}
    }
}
