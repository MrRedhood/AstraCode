package com.astracode.app

import org.json.JSONObject

internal fun workspaceLinuxAlias(workspace:String)="astra-"+contentId(workspace.toByteArray()).take(16)
private fun linuxAlias(alias:String)=alias.matches(Regex("astra-[a-f0-9]{16}(?:-[a-f0-9]{8})?"))
internal enum class LinuxEnvironmentDialect { MODERN, LEGACY }
internal fun linuxDialect(help:String):LinuxEnvironmentDialect?=when{
    Regex("(?m)--name(?:[ =,]|$)").containsMatchIn(help)->LinuxEnvironmentDialect.MODERN
    "--override-alias" in help->LinuxEnvironmentDialect.LEGACY
    else->null
}
internal fun linuxInstallCommand(alias:String,dialect:LinuxEnvironmentDialect):String{
    require(linuxAlias(alias))
    val command=if(dialect==LinuxEnvironmentDialect.MODERN)"proot-distro install --name "+shellQuote(alias)+" debian:bookworm"
        else "proot-distro install --override-alias "+shellQuote(alias)+" debian"
    return "set -e\n"+command+"\n"+linuxProbeCommand(alias)
}
internal fun linuxProbeCommand(alias:String):String{
    require(linuxAlias(alias))
    return "proot-distro login --isolated "+shellQuote(alias)+" -- /bin/sh -c "+shellQuote("set -e; test -r /etc/os-release; printf 'ASTRA_LINUX:%s\\n' \"$(uname -m)\"; grep '^ID=' /etc/os-release")
}
internal fun linuxArchitecture(raw:String):String=raw.lines().filter{it.startsWith("ASTRA_LINUX:")}.singleOrNull()?.substringAfter(':')
    ?.takeIf{it.matches(Regex("[A-Za-z0-9_.-]{1,32}"))} ?:error("No verified Linux userspace architecture.")
internal fun linuxProjectCommand(alias:String,script:String,bindProject:Boolean):String{
    require(linuxAlias(alias) && script.length in 1..1200 && cleaned(script)==script)
    return "set -e\n"+(if(bindProject)"case \"DOLLARPWD\" in *:*) exit 2;; esac\n".replace("DOLLAR","$") else "")+"proot-distro login --isolated "+(if(bindProject)"--bind \"DOLLARPWD:/workspace\" ".replace("DOLLAR","$") else "")+shellQuote(alias)+
        " -- /bin/bash -lc "+shellQuote((if(bindProject)"cd /workspace && " else "")+script)
}
internal data class LinuxEnvironmentSnapshot(val id:String,val sourceAlias:String,val architecture:String,val hash:String,val bytes:Long){
    init{require(id.matches(Regex("[a-f0-9]{32}")) && linuxAlias(sourceAlias) && architecture.matches(Regex("[A-Za-z0-9_.-]{1,32}")) && hash.matches(Regex("[a-f0-9]{64}")) && bytes>0)}
    fun encode()=JSONObject().put("id",id).put("alias",sourceAlias).put("arch",architecture).put("sha",hash).put("bytes",bytes).toString()
    companion object{
        fun decode(raw:String):LinuxEnvironmentSnapshot{
            val o=JSONObject(raw)
            return LinuxEnvironmentSnapshot(o.getString("id"),o.getString("alias"),o.getString("arch"),o.getString("sha"),o.getLong("bytes"))
        }
    }
}
internal fun linuxSnapshotCommand(alias:String,id:String):String{
    require(linuxAlias(alias) && id.matches(Regex("[a-f0-9]{32}")))
    return """
set -e
umask 077
root="DOLLARHOME/.astracode-linux-snapshots"
test ! -L "DOLLARroot"
mkdir -p "DOLLARroot"
test ! -e "DOLLARroot/ID.oci.tar.gz"; test ! -L "DOLLARroot/ID.oci.tar.gz"
sessions=$(proot-distro ps)
test -z "$(printf '%s\n' "DOLLARsessions" | awk -v name=ALIAS 'DOLLAR2==name{print DOLLAR1}')"
tmp=$(mktemp -d "DOLLARroot/.snapshot-XXXXXXXX")
trap 'rm -rf -- "DOLLARtmp"' EXIT
proot-distro backup ALIAS --type oci --output "DOLLARtmp/backup.oci.tar.gz"
test -s "DOLLARtmp/backup.oci.tar.gz"
hash=$(sha256sum "DOLLARtmp/backup.oci.tar.gz" | cut -d ' ' -f 1)
size=$(wc -c < "DOLLARtmp/backup.oci.tar.gz" | tr -d ' ')
mv -T -n -- "DOLLARtmp/backup.oci.tar.gz" "DOLLARroot/ID.oci.tar.gz"
test ! -e "DOLLARtmp/backup.oci.tar.gz"
test ! -L "DOLLARtmp/backup.oci.tar.gz"
printf 'ASTRA_SNAPSHOT:%s:%s\n' "DOLLARhash" "DOLLARsize"
""".trimIndent().replace("DOLLAR","$").replace("ID",id).replace("ALIAS",shellQuote(alias))
}
internal fun parseLinuxSnapshot(raw:String,id:String,alias:String,architecture:String):LinuxEnvironmentSnapshot{
    val marker=Regex("ASTRA_SNAPSHOT:([a-f0-9]{64}):([0-9]+)")
    val match=raw.lines().mapNotNull{marker.matchEntire(it)}.singleOrNull() ?:error("Missing verified snapshot receipt")
    return LinuxEnvironmentSnapshot(id,alias,architecture,match.groupValues[1],match.groupValues[2].toLong())
}
internal fun linuxRestoreCommand(snapshot:LinuxEnvironmentSnapshot,newAlias:String):String{
    require(linuxAlias(newAlias) && newAlias!=snapshot.sourceAlias)
    val file="DOLLARHOME/.astracode-linux-snapshots/"+snapshot.id+".oci.tar.gz"
    return """
set -e
test "$(uname -m)" = 'ARCH'
file="FILE"
test ! -L "DOLLARHOME/.astracode-linux-snapshots"
test -f "DOLLARfile"; test ! -L "DOLLARfile"
test "$(sha256sum "DOLLARfile" | cut -d ' ' -f 1)" = 'HASH'
test "$(wc -c < "DOLLARfile" | tr -d ' ')" = 'SIZE'
proot-distro install --name NEW "DOLLARfile"
""".trimIndent().replace("FILE",file).replace("DOLLAR","$").replace("ARCH",snapshot.architecture).replace("HASH",snapshot.hash).replace("SIZE",snapshot.bytes.toString()).replace("NEW",shellQuote(newAlias))+"\n"+linuxProbeCommand(newAlias)
}
