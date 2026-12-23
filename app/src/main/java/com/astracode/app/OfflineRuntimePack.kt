package com.astracode.app

import org.json.JSONObject

private val packName=Regex("[a-z0-9][a-z0-9+.-]{0,79}")
private val packVersion=Regex("[A-Za-z0-9][A-Za-z0-9.+:~_-]{0,119}")
private val packId=Regex("[a-f0-9]{32}")
private val packHash=Regex("[a-f0-9]{64}")
internal fun offlinePackageNames():Set<String> = PhoneRuntime.packages.flatMap{it.packages.split(' ')}.filter{it.isNotBlank() && it!="tur-repo"}.toSet()
internal fun parseOfflinePlan(wanted:Set<String>,raw:String):Map<String,String>{
    require(wanted.isNotEmpty() && wanted.all{it in offlinePackageNames()})
    val provisional=raw.lines().filter{it.startsWith("Inst ")}.associate{line->
        val match=Regex("""Inst ([a-z0-9][a-z0-9+.-]{0,79}) \(([^\s)]+)(?:\s+[^)]*)?\)""").matchEntire(line) ?:error("Unsupported package simulation or upgrade.")
        match.groupValues[1] to match.groupValues[2]
    }
    require(wanted.all{it in provisional}){"Choose supported packages not already installed."}
    return parseAptRecipePlan(provisional.filterKeys{it in wanted},raw)
}
internal data class OfflineRuntimePack(val id:String,val baseline:String,val manifest:String,val packages:Map<String,String>){
    fun validate(){
        require(id.matches(packId) && baseline.matches(packHash) && manifest.matches(packHash))
        require(packages.size in 1..100 && packages.keys.all{it.matches(packName)} && packages.values.all{it.matches(packVersion)})
    }
    fun encode():String{validate();return JSONObject().put("id",id).put("baseline",baseline).put("manifest",manifest).put("packages",JSONObject(packages.toSortedMap())).toString()}
    companion object{
        fun decode(raw:String):OfflineRuntimePack{
            require(raw.length<=24000)
            val map=ContractJson(raw).parse() as? Map<*,*> ?:error("Invalid offline pack")
            require(map.keys==setOf("id","baseline","manifest","packages"))
            val packages=(map["packages"] as? Map<*,*> ?:error("Missing package inventory")).entries.associate{(k,v)->(k as? String ?:error("Invalid package")) to (v as? String ?:error("Invalid version"))}
            fun string(key:String)=map[key] as? String ?:error("Missing pack field")
            return OfflineRuntimePack(string("id"),string("baseline"),string("manifest"),packages).also{it.validate()}
        }
    }
}
private val packShell="""
set -euo pipefail
umask 077
export LC_ALL=C
command -v apt-get >/dev/null
command -v dpkg-deb >/dev/null
command -v sha256sum >/dev/null
baseline() {
  { dpkg --print-architecture; uname -m; dpkg-query -W -f='DOLLAR{binary:Package}\tDOLLAR{Version}\tDOLLAR{db:Status-Abbrev}\n' | LC_ALL=C sort; } | sha256sum | cut -d ' ' -f 1
}
""".trimIndent().replace("DOLLAR","$")
internal fun offlineProbe(names:Set<String>):String{
    require(names.isNotEmpty() && names.size<=12 && names.all{it in offlinePackageNames()})
    return packShell+"\nprintf 'ASTRA_BASE:%s\\n' \"$(baseline)\"\napt-get -s --no-upgrade --no-remove install "+names.sorted().joinToString(" "){shellQuote(it)}
}
internal fun offlineBaseline(raw:String):String=raw.lines().filter{it.startsWith("ASTRA_BASE:")}.singleOrNull()?.substringAfter(':')?.takeIf{it.matches(packHash)}?:error("No exact package-manager baseline.")
internal fun offlineDownload(id:String,baseline:String,plan:Map<String,String>):String{
    require(id.matches(packId) && baseline.matches(packHash) && plan.size in 1..100 && plan.keys.all{it.matches(packName)} && plan.values.all{it.matches(packVersion)})
    val exact=plan.toSortedMap().entries.joinToString(" "){shellQuote(it.key+"="+it.value)}
    val expected=plan.toSortedMap().entries.joinToString("\n"){it.key+"="+it.value}
    return packShell+"\n"+"""
test "$(baseline)" = 'BASE'
root="DOLLARHOME/.astracode-offline-packs"
test ! -L "DOLLARroot"
mkdir -p "DOLLARroot"
test -d "DOLLARroot"; test ! -L "DOLLARroot/ID"
test ! -e "DOLLARroot/ID"
tmp=$(mktemp -d "DOLLARroot/.download-XXXXXXXX")
trap 'rm -rf -- "DOLLARtmp"' EXIT
cd "DOLLARtmp"
apt-get download EXACT
for file in ./*.deb; do
  test -f "DOLLARfile"; test ! -L "DOLLARfile"
  p=$(dpkg-deb -f "DOLLARfile" Package)
  v=$(dpkg-deb -f "DOLLARfile" Version)
  a=$(dpkg-deb -f "DOLLARfile" Architecture)
  test "DOLLARa" = all || test "DOLLARa" = "$(dpkg --print-architecture)"
  printf '%s=%s\n' "DOLLARp" "DOLLARv"
done | LC_ALL=C sort > inventory
printf '%s\n' 'EXPECTED' > requested
cmp inventory requested
sha256sum ./*.deb > manifest.sha256
rm inventory requested
test "$(baseline)" = 'BASE'
digest=$(sha256sum manifest.sha256 | cut -d ' ' -f 1)
cd "DOLLARroot"
mv -T -n -- "DOLLARtmp" "DOLLARroot/ID"
test ! -e "DOLLARtmp"
test ! -L "DOLLARtmp"
trap - EXIT
printf 'ASTRA_PACK:%s\n' "DOLLARdigest"
""".trimIndent().replace("DOLLAR","$").replace("BASE",baseline).replace("ID",id).replace("EXACT",exact).replace("EXPECTED",expected)
}
internal fun offlineManifest(raw:String):String=raw.lines().filter{it.startsWith("ASTRA_PACK:")}.singleOrNull()?.substringAfter(':')?.takeIf{it.matches(packHash)} ?:error("No verified package manifest.")
internal fun offlineInstall(pack:OfflineRuntimePack,simulate:Boolean):String{
    pack.validate()
    return packShell+"\n"+"""
test "$(baseline)" = 'BASE'
root="DOLLARHOME/.astracode-offline-packs"
test ! -L "DOLLARroot"; test ! -L "DOLLARroot/ID"
cd "DOLLARroot/ID"
test -f manifest.sha256; test ! -L manifest.sha256
test "$(sha256sum manifest.sha256 | cut -d ' ' -f 1)" = 'HASH'
for file in ./*.deb; do test -f "DOLLARfile"; test ! -L "DOLLARfile"; done
test "$(find . -maxdepth 1 -type f -name '*.deb' | wc -l | tr -d ' ')" = 'COUNT'
sha256sum -c manifest.sha256 >/dev/null
apt-get SIM --no-download --no-upgrade --no-remove install ./*.deb
""".trimIndent().replace("DOLLAR","$").replace("BASE",pack.baseline).replace("ID",pack.id).replace("HASH",pack.manifest).replace("COUNT",pack.packages.size.toString()).replace("SIM",if(simulate)"-s" else "-y")
}
