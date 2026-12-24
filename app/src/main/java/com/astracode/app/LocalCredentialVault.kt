package com.astracode.app

internal const val localCredentialSlot="local-credential-vault-v1"
internal fun credentialAlias(input:String):String=input.trim().also{
    require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,47}")) && cleaned(it)==it){"Use a short alphanumeric alias without secret values."}
}
internal fun validCredentialValue(value:String){
    require(value.length in 1..4096 && value.toByteArray(Charsets.UTF_8).size<=8192 && '\u0000' !in value)
}
internal class LocalCredentialVault(private val records:ProjectRecords){
    private fun read():Map<String,String>{
        val map=records.read(localCredentialSlot)
        require(map.size<=24)
        map.forEach{(name,value)->require(credentialAlias(name)==name);validCredentialValue(value)}
        return map
    }
    fun aliases():List<String> = read().keys.sorted()
    fun put(alias:String,value:String,replace:Boolean=false){
        val safe=credentialAlias(alias);validCredentialValue(value)
        val old=read()
        require(old.size<24||safe in old){"Remove a stored credential before adding another."}
        require(safe !in old||replace){"Credential already exists; review replacement."}
        records.save(localCredentialSlot,old+(safe to value))
    }
    fun get(alias:String):String=read()[credentialAlias(alias)]?:error("Credential unavailable")
    fun remove(alias:String){val safe=credentialAlias(alias);val old=read();require(safe in old);records.save(localCredentialSlot,old-safe)}
}
