package com.astracode.app
import com.astracode.app.storage.WorkspaceSafety
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal data class RemoteDevTarget(val host:String,val name:String){
    init{
        require(host.matches(Regex("(?:[A-Za-z0-9_][\\w.-]*@)?[A-Za-z0-9][A-Za-z0-9.-]{0,120}")) && host.length<=180)
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,31}")))
    }
    val label get()="$host:~/.astracode-workspaces/$name"
    val session get()="astra-$name"
    fun ssh(body:String)="ssh -T -o BatchMode=yes -o StrictHostKeyChecking=yes -o ClearAllForwardings=yes -o ForwardAgent=no -o ConnectTimeout=15 -o ServerAliveInterval=10 -o ServerAliveCountMax=2 "+shellQuote(host)+" "+shellQuote("sh -c "+shellQuote(body))
}
private val remoteHidden=setOf("build","dist","node_modules","vendor",".git",".gradle",".idea",".env","local.properties","google-services.json","service-account.json","credentials.json","gradle.properties.private")
internal fun remoteDevPath(raw:String):String{
    WorkspaceSafety.validatePath(raw)
    require(raw.length<=240 && raw.matches(Regex("[A-Za-z0-9_./ @+-]+")) && raw.split('/').none{it.startsWith(".")||it.lowercase() in remoteHidden}
        && !WorkspaceSafety.isReservedPath(raw) && !isSigningMaterial(raw))
    return raw
}
private fun remoteWorkspaceGuard(target:RemoteDevTarget,create:Boolean):String{
    val d='$'
    val baseAction=if(create)"mkdir -p -- \"${d}base\"" else "test -d \"${d}base\""
    return """set -eu
umask 077
cd "${d}HOME"
base="${d}(pwd -P)/.astracode-workspaces"
test ! -L "${d}base"
${baseAction}
work="${d}base/${target.name}"
test ! -L "${d}work"
"""+if(create)"""mkdir -- "${d}work"
cd "${d}work"
""" else """test -d "${d}work"
test -f "${d}work/.astra-ready"
test ! -L "${d}work/.astra-ready"
cd "${d}work"
test "${d}(pwd -P)" = "${d}work"
"""
}
internal fun remoteWorkspaceCreate(target:RemoteDevTarget):String=remoteWorkspaceGuard(target,true)+"""
tar -xf -
touch .astra-ready
printf 'ASTRA_WORKSPACE_READY\n'
"""
internal fun remoteWorkspaceList(target:RemoteDevTarget):String=remoteWorkspaceGuard(target,false)+"""
find . -maxdepth 8 -type f ! -path '*/.*' ! -path '*/node_modules/*' ! -path '*/build/*' -print | LC_ALL=C sort | head -200
"""
private fun remoteFileGuard(target:RemoteDevTarget,path:String):String{
    val d='$';require(isAiWorkspaceTextFile(remoteDevPath(path)))
    return remoteWorkspaceGuard(target,false)+"""file="${d}work/"${shellQuote(path)}
test -f "${d}file"
test ! -L "${d}file"
test "${d}(realpath -e -- "${d}file")" = "${d}file"
test "${d}(wc -c < "${d}file")" -le 32768
"""
}
internal fun remoteSourceRead(target:RemoteDevTarget,path:String):String{
    val d='$'
    return remoteFileGuard(target,path)+"""printf 'ASTRA_SOURCE_SHA '
sha256sum -- "${d}file" | cut -d ' ' -f 1
printf 'ASTRA_SOURCE_BEGIN\n'
base64 < "${d}file" | tr -d '\n'
printf '\nASTRA_SOURCE_END\n'
"""
}
internal data class RemoteSourceReceipt(val path:String,val text:String,val sha:String){
    init{require(isAiWorkspaceTextFile(remoteDevPath(path)) && text.toByteArray().size<=32768 && cleaned(text)==text && sha.matches(Regex("[a-f0-9]{64}")) && cacheDigest(text.byteInputStream())==sha)}
}
internal fun decodeRemoteSource(path:String,output:String):RemoteSourceReceipt{
    val lines=output.lines()
    val hashes=lines.filter{it.startsWith("ASTRA_SOURCE_SHA ")}
    val begin=lines.indexOf("ASTRA_SOURCE_BEGIN");val end=lines.indexOf("ASTRA_SOURCE_END")
    require(hashes.size==1 && begin>=0 && end==begin+2)
    val bytes=Base64.getDecoder().decode(lines[begin+1]);require(bytes.size<=32768)
    val sha=cacheDigest(bytes.inputStream());require(hashes.single()=="ASTRA_SOURCE_SHA "+sha){"Remote file digest mismatch."}
    val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    return RemoteSourceReceipt(path,text,sha)
}
internal fun remoteSourceWrite(target:RemoteDevTarget,receipt:RemoteSourceReceipt,nextHash:String):String{
    require(nextHash.matches(Regex("[a-f0-9]{64}")))
    val d='$'
    return remoteFileGuard(target,receipt.path)+"""test ! -L .astra-edit.lock
exec 9>.astra-edit.lock
flock -x 9
test "${d}(sha256sum -- "${d}file" | cut -d ' ' -f 1)" = '${receipt.sha}'
tmp=${d}(mktemp -- "${d}work/.astra-write-XXXXXXXX")
trap 'rm -f -- "${d}tmp"' EXIT
cat > "${d}tmp"
test "${d}(wc -c < "${d}tmp")" -le 32768
test "${d}(sha256sum -- "${d}tmp" | cut -d ' ' -f 1)" = '$nextHash'
test "${d}(realpath -e -- "${d}file")" = "${d}file"
test "${d}(sha256sum -- "${d}file" | cut -d ' ' -f 1)" = '${receipt.sha}'
chmod --reference="${d}file" "${d}tmp"
mv -- "${d}tmp" "${d}file"
printf 'ASTRA_SOURCE_SAVED %s\n' '$nextHash'
"""
}
internal fun remoteSessionStart(target:RemoteDevTarget):String=remoteWorkspaceGuard(target,false)+"""
test ! -L .astra-session.lock
exec 9>.astra-session.lock
flock -w 8 -x 9
if ! tmux has-session -t ${shellQuote("="+target.session)} 2>/dev/null; then
    # Wait for the actual new interactive shell prompt, not merely session existence.
    # Explicit clean POSIX shell avoids startup-profile races and unexpected login commands.
    ready="ASTRA_READY_${'$'}(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
    printf '%s\n' "${'$'}ready" | grep -Eq '^ASTRA_READY_[0-9a-f]{16}$'
    ids=${'$'}(tmux new-session -d -P -F '#{session_id} #{pane_id}' -s ${shellQuote(target.session)} -c "${'$'}work" env ENV=/dev/null "PS1=${'$'}ready > " /bin/sh -i 9>&-)
    set -- ${'$'}ids
    test "${'$'}#" -eq 2
    session_id="${'$'}1"
    pane_id="${'$'}2"
    printf '%s\n' "${'$'}session_id" | grep -Eq '^\${'$'}[0-9]+$'
    printf '%s\n' "${'$'}pane_id" | grep -Eq '^%[0-9]+$'
    # Only an exact session ID returned by this creation may be cleaned up.
    trap 'tmux kill-session -t "${'$'}session_id" 2>/dev/null || true' EXIT
    n=0
    while test "${'$'}n" -lt 70; do
        if tmux capture-pane -p -t "${'$'}pane_id" | grep -Fq "${'$'}ready >"; then
            trap - EXIT
            printf 'ASTRA_SESSION_READY new\n'
            exit 0
        fi
        n=${'$'}((n + 1))
        sleep 0.1
    done
    printf 'New remote shell did not display its ready prompt\n' >&2
    exit 1
fi
# Existing session is never restarted or probed by sending commands.
tmux has-session -t ${shellQuote("="+target.session)}
printf 'ASTRA_SESSION_READY existing\n'
"""
internal fun remoteSessionCapture(target:RemoteDevTarget):String=remoteWorkspaceGuard(target,false)+
    "tmux capture-pane -p -S -120 -t "+shellQuote("="+target.session+":0.0")
internal fun remoteSessionSend(target:RemoteDevTarget,line:String):String{
    require(line.length in 1..2000 && cleaned(line)==line && line.none(Char::isISOControl))
    val pane=shellQuote("="+target.session+":0.0")
    return remoteWorkspaceGuard(target,false)+"tmux send-keys -l -t "+pane+" -- "+shellQuote(line)+"\ntmux send-keys -t "+pane+" Enter"
}
internal fun remoteSessionStop(target:RemoteDevTarget):String=remoteWorkspaceGuard(target,false)+
    "tmux kill-session -t "+shellQuote("="+target.session)

internal suspend fun DevelopmentRun.createRemoteDevelopmentWorkspace(target:RemoteDevTarget):String{
    projectRoot();require(ChatTool.READ in enabled() && ChatTool.TERMINAL in enabled())
    val files=withContext(Dispatchers.IO){projectSources(storage).filterKeys{runCatching{remoteDevPath(it)}.isSuccess}}
    require(files.isNotEmpty() && files.size<=2000 && files.values.sumOf{it.toByteArray().size.toLong()}<=16L*1024*1024)
    val digest=sourceFingerprint(files)
    check(gate.review("Create independent remote workspace?",target.label+"\nSend "+files.size+" eligible saved text files, source fingerprint "+digest+
        "\nReview file names and content for secrets. No binary assets, hidden files or signing material sent. Existing remote workspaces are never overwritten; failed partial creation remains separately on host.\n"+files.keys.sorted().joinToString("\n"),"Create remote workspace"))
    val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.toPath(),"astra-remote-stage-").toFile().canonicalFile}
    try{
        withContext(Dispatchers.IO){files.forEach{(path,text)->File(stage,remoteDevPath(path)).apply{parentFile?.mkdirs();writeText(text)}}}
        val result=commandOnline("set -eo pipefail\ntar -cf - -C "+shellQuote(stage.absolutePath)+" . | "+target.ssh(remoteWorkspaceCreate(target)),privateOutput=true)
        require(result.ok && "ASTRA_WORKSPACE_READY" in result.text){"Remote workspace creation not verified. Inspect the chosen remote directory before retrying."}
        return "Created reviewed remote workspace "+target.label+" with "+files.size+" saved text files."
    }finally{withContext(NonCancellable+Dispatchers.IO){eraseCanvasPreview(stage)}}
}
internal suspend fun DevelopmentRun.readRemoteDevelopmentSource(target:RemoteDevTarget,path:String):RemoteSourceReceipt{
    require(ChatTool.READ in enabled() && ChatTool.TERMINAL in enabled())
    check(gate.review("Read remote source?",target.label+"/"+remoteDevPath(path)+"\nRead bounded text into local editor; no model or third-party delivery.","Read file"))
    val result=commandOnline(target.ssh(remoteSourceRead(target,path)),privateOutput=true)
    require(result.ok);return decodeRemoteSource(path,result.text)
}
internal suspend fun DevelopmentRun.saveRemoteDevelopmentSource(target:RemoteDevTarget,receipt:RemoteSourceReceipt,next:String):RemoteSourceReceipt{
    require(ChatTool.WRITE in enabled() && ChatTool.TERMINAL in enabled())
    require(next.toByteArray().size<=32768 && cleaned(next)==next)
    val digest=cacheDigest(next.byteInputStream())
    if(digest==receipt.sha)return receipt
    check(gate.review("Apply reviewed remote edit?",target.label+"/"+receipt.path+"\nExpected SHA "+receipt.sha+"\nNew SHA "+digest+"\n"+Revision(receipt.path,receipt.text,next).diff(),"Apply exact remote edit"))
    val temp=withContext(Dispatchers.IO){File.createTempFile("astra-remote-edit-",".txt",app.cacheDir).apply{writeText(next)}}
    try{
        val result=commandOnline("cat "+shellQuote(temp.absolutePath)+" | "+target.ssh(remoteSourceWrite(target,receipt,digest)),privateOutput=true)
        require(result.ok && "ASTRA_SOURCE_SAVED "+digest in result.text){"Remote edit not confirmed. Re-read the remote file before another attempt."}
        return RemoteSourceReceipt(receipt.path,next,digest)
    }finally{withContext(NonCancellable+Dispatchers.IO){temp.delete()}}
}

