package com.astracode.app

import org.json.JSONObject

internal fun validateWheelRequirements(raw:String):Set<String>{
    require(raw.length in 1..100000 && cleaned(raw)==raw && '\u0000' !in raw)
    val entries=mutableListOf<String>();var pending=""
    raw.lines().forEach{line->
        val text=line.trim()
        if(text.isEmpty() || text.startsWith("#"))return@forEach
        require(!text.contains('#'))
        pending+=text.removeSuffix("\\").trim()+" "
        if(!text.endsWith("\\")){entries+=pending.trim();pending=""}
    }
    require(pending.isBlank() && entries.size in 1..200)
    val names=linkedSetOf<String>()
    val format=Regex("""([A-Za-z0-9][A-Za-z0-9_.-]{0,79})(?:\[[A-Za-z0-9_,.-]+\])?==[A-Za-z0-9][A-Za-z0-9.+!_-]{0,79}(?:\s+--hash=sha256:[a-f0-9]{64})+""")
    entries.forEach{entry->
        val m=format.matchEntire(entry) ?:error("Only exact pinned public wheel requirements with SHA-256 hashes are supported.")
        require(names.add(m.groupValues[1].lowercase().replace(Regex("[-_.]+"),"-"))){"Duplicate locked package."}
    }
    return names
}
private val wheelHash=Regex("[a-f0-9]{64}")
internal data class WheelPoolIdentity(val lock:String,val runtime:String){
    init{require(lock.matches(wheelHash) && runtime.matches(wheelHash))}
    val key get()=contentId((lock+"\n"+runtime).toByteArray())
}
internal data class WheelPoolReceipt(val identity:WheelPoolIdentity,val manifest:String,val count:Int,val at:Long){
    init{require(manifest.matches(wheelHash) && count in 1..500 && at>0)}
    fun encode()=JSONObject().put("lock",identity.lock).put("runtime",identity.runtime).put("manifest",manifest).put("count",count).put("at",at).toString()
    companion object{
        fun decode(raw:String):WheelPoolReceipt{
            val o=JSONObject(raw);return WheelPoolReceipt(WheelPoolIdentity(o.getString("lock"),o.getString("runtime")),o.getString("manifest"),o.getInt("count"),o.getLong("at"))
        }
    }
}
private val wheelProbePrefix="""
set -euo pipefail
umask 077
runtime_hash(){
 python -c 'import platform,sys,sysconfig; print(sys.implementation.name,sys.version_info[:3],sys.platform,platform.machine(),sysconfig.get_platform(),sysconfig.get_config_var("SOABI"))' | sha256sum | cut -d ' ' -f 1
}
lock_hash(){ sha256sum requirements.txt | cut -d ' ' -f 1; }
test -f requirements.txt; test ! -L requirements.txt
""".trimIndent()
internal fun wheelPoolProbe()=wheelProbePrefix+"\nprintf 'ASTRA_WHEEL_LOCK:%s\\nASTRA_WHEEL_RUNTIME:%s\\n' \"$(lock_hash)\" \"$(runtime_hash)\""
internal fun parseWheelPoolIdentity(raw:String):WheelPoolIdentity{
    fun marker(prefix:String)=raw.lines().filter{it.startsWith(prefix)}.singleOrNull()?.removePrefix(prefix)?.takeIf{it.matches(wheelHash)} ?:error("Missing wheel identity.")
    return WheelPoolIdentity(marker("ASTRA_WHEEL_LOCK:"),marker("ASTRA_WHEEL_RUNTIME:"))
}
internal fun wheelPoolDownload(identity:WheelPoolIdentity):String = wheelProbePrefix+"\n"+"""
test "$(lock_hash)" = 'LOCK'
test "$(runtime_hash)" = 'RUNTIME'
root="DOLLARHOME/.astracode-wheel-pool"
test ! -L "DOLLARroot"; mkdir -p "DOLLARroot"
test ! -e "DOLLARroot/KEY"; test ! -L "DOLLARroot/KEY"
tmp=$(mktemp -d "DOLLARroot/.download-XXXXXXXX")
trap 'rm -rf -- "DOLLARtmp"' EXIT
PIP_CONFIG_FILE=/dev/null python -m pip --isolated --disable-pip-version-check download --index-url https://pypi.org/simple --no-cache-dir --only-binary=:all: --require-hashes -r requirements.txt -d "DOLLARtmp"
test "$(lock_hash)" = 'LOCK'; test "$(runtime_hash)" = 'RUNTIME'
cd "DOLLARtmp"
count=0
for wheel in ./*.whl; do test -f "DOLLARwheel"; test ! -L "DOLLARwheel"; count=$((count+1)); done
test "DOLLARcount" -gt 0; test "DOLLARcount" -le 500
test "$(du -sk . | cut -f 1)" -le 1048576
sha256sum ./*.whl > manifest.sha256
hash=$(sha256sum manifest.sha256 | cut -d ' ' -f 1)
cd "DOLLARroot"
mv -T -n -- "DOLLARtmp" "DOLLARroot/KEY"
test ! -e "DOLLARtmp"
test ! -L "DOLLARtmp"
trap - EXIT
printf 'ASTRA_WHEEL_PACK:%s:%s\n' "DOLLARhash" "DOLLARcount"
""".trimIndent().replace("DOLLAR","$").replace("LOCK",identity.lock).replace("RUNTIME",identity.runtime).replace("KEY",identity.key)
internal fun wheelPoolReceipt(raw:String,identity:WheelPoolIdentity,at:Long):WheelPoolReceipt{
    val regex=Regex("ASTRA_WHEEL_PACK:([a-f0-9]{64}):([0-9]+)")
    val match=raw.lines().mapNotNull{regex.matchEntire(it)}.singleOrNull() ?:error("Missing validated wheel pool receipt")
    return WheelPoolReceipt(identity,match.groupValues[1],match.groupValues[2].toInt(),at)
}
internal fun wheelPoolInstall(receipt:WheelPoolReceipt,environment:String):String{
    require(environment.matches(Regex("astra-[a-f0-9]{16}-[a-f0-9]{8}")))
    return wheelProbePrefix+"\n"+"""
test "$(lock_hash)" = 'LOCK'; test "$(runtime_hash)" = 'RUNTIME'
root="DOLLARHOME/.astracode-wheel-pool"
pack="DOLLARroot/KEY"
test ! -L "DOLLARroot"; test ! -L "DOLLARpack"; test -f "DOLLARpack/manifest.sha256"; test ! -L "DOLLARpack/manifest.sha256"
(
 cd "DOLLARpack"
 test "$(sha256sum manifest.sha256 | cut -d ' ' -f 1)" = 'HASH'
 count=0
 for wheel in ./*.whl; do test -f "DOLLARwheel"; test ! -L "DOLLARwheel"; count=$((count+1)); done
 test "DOLLARcount" = 'COUNT'
 sha256sum -c manifest.sha256 >/dev/null
)
envroot="DOLLARHOME/.astracode-python-envs"
test ! -L "DOLLARenvroot"; mkdir -p "DOLLARenvroot"
venv="DOLLARenvroot/ENVNAME"
test ! -e "DOLLARvenv"; test ! -L "DOLLARvenv"
mkdir "DOLLARvenv"
trap 'rm -rf -- "DOLLARvenv"' EXIT
python -m venv "DOLLARvenv"
PIP_CONFIG_FILE=/dev/null "DOLLARvenv/bin/python" -m pip --isolated --disable-pip-version-check install --no-index --find-links "DOLLARpack" --only-binary=:all: --require-hashes -r requirements.txt
"DOLLARvenv/bin/python" -m pip --isolated --disable-pip-version-check check
test "$(lock_hash)" = 'LOCK'; test "$(runtime_hash)" = 'RUNTIME'
trap - EXIT
printf 'ASTRA_WHEEL_ENV:%s\n' "DOLLARvenv"
""".trimIndent().replace("DOLLAR","$").replace("LOCK",receipt.identity.lock).replace("RUNTIME",receipt.identity.runtime).replace("KEY",receipt.identity.key).replace("HASH",receipt.manifest).replace("COUNT",receipt.count.toString()).replace("ENVNAME",environment)
}
internal fun wheelEnvironmentPath(raw:String,environment:String):String{
    require(environment.matches(Regex("astra-[a-f0-9]{16}-[a-f0-9]{8}")))
    return raw.lines().filter{it.startsWith("ASTRA_WHEEL_ENV:")}.singleOrNull()?.substringAfter(':')
        ?.takeIf{it.startsWith('/') && it.endsWith("/.astracode-python-envs/"+environment) && it.matches(Regex("[A-Za-z0-9_./+ -]{1,500}")) && it.split('/').none{part->part==".." || part=="."}}
        ?:error("No verified local venv path.")
}
