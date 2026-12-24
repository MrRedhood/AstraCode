package com.astracode.app

internal const val offlineTestWatchSlot="offline-test-watch-v1"
internal data class OfflineTestBaseline(val hashes:Map<String,String>){
    fun changed(next:OfflineTestBaseline)= (hashes.keys+next.hashes.keys).filter{hashes[it]!=next.hashes[it]}.toSet()
    companion object{
        fun from(sources:Map<String,String>)=OfflineTestBaseline(sources.mapValues{contentId(it.value.toByteArray(Charsets.UTF_8))})
        fun decode(rows:Map<String,String>):OfflineTestBaseline{
            require(rows.size<=2000 && rows.values.all{it.matches(Regex("[a-f0-9]{64}"))})
            return OfflineTestBaseline(rows)
        }
    }
}
internal fun canRunAutomaticLocalTest(privateProject:Boolean,readAllowed:Boolean,terminalAllowed:Boolean,terminalAutomatic:Boolean,
    dirty:Boolean,pending:Boolean,plan:Boolean,observedScope:String,savedScope:String)=
    privateProject&&readAllowed&&terminalAllowed&&terminalAutomatic&&!dirty&&!pending&&!plan&&observedScope==savedScope

internal fun DevelopmentRun.testWatchAllowed(scope:String,saved:String)=canRunAutomaticLocalTest(
    latest?.invoke()?.privateProject==true,ChatTool.READ in enabled(),ChatTool.TERMINAL in enabled(),
    permissions.automatic(ChatTool.TERMINAL),dirty(),pending,prefs.getBoolean("chat-plan-$workspace",false),scope,saved)


internal fun encodeOfflineTestScope(commands:List<String>):String{
    require(commands.size in 1..8&&commands.distinct().size==commands.size&&commands.all{it.length in 1..4096&&it==cleaned(it)})
    return org.json.JSONArray(commands).toString()
}
internal fun decodeOfflineTestScope(raw:String):List<String>{
    val items=(ContractJson(raw,50000).parse() as? List<*>?:error("Invalid stored exact local test scope")).map{it as? String?:error("Invalid command")}
    encodeOfflineTestScope(items)
    return items
}
