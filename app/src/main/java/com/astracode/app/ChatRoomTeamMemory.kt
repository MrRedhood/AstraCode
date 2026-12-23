package com.astracode.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal fun roomTeamEnabledKey(thread:String) = "chat-room-team-enabled-" + thread

internal fun roomAgentIdentity(agent: ChatAgent): String {
    require(agent.route.cli == null && agent.route.web == null && agent.route.model.isNotBlank()) { "Only configured API agents can be saved in a room." }
    require(listOf(agent.role,agent.route.model).all { it.length in 1..160 && cleaned(it)==it && it.none(Char::isISOControl) })
    val identity = JSONArray(listOf(agent.role,agent.route.provider.id,agent.route.model,agent.baseUrl)).toString()
    return contentId(identity.toByteArray(Charsets.UTF_8))
}
internal data class SavedRoomTeam(val fingerprints: List<String>,val synthesis: Boolean) {
    init { require(fingerprints.size in 2..4 && fingerprints.distinct().size==fingerprints.size) }
    fun resolve(choices: List<ChatAgent>): List<ChatAgent>? {
        val candidates = choices.mapNotNull { agent -> runCatching { roomAgentIdentity(agent) to agent }.getOrNull() }
        return fingerprints.map { expected -> candidates.filter { it.first==expected }.map { it.second }.distinct().singleOrNull() ?: return null }
    }
}
internal class ChatRoomTeamMemory(context:Context,workspace:String) {
    private val records=ProjectRecords(context,workspace)
    private val slot="chat-room-teams"
    private fun checkThread(thread:String) { require(thread.matches(Regex("[A-Za-z0-9_-]{1,100}"))) }
    fun read(thread:String): SavedRoomTeam? {
        checkThread(thread)
        val stored=records.read(slot)[thread] ?: return null
        val json=JSONObject(stored)
        val ids=json.getJSONArray("members")
        return SavedRoomTeam(List(ids.length(),ids::getString),json.getBoolean("synthesis"))
    }
    @Synchronized fun save(thread:String,agents:List<ChatAgent>,synthesis:Boolean) {
        checkThread(thread)
        val room=SavedRoomTeam(agents.map(::roomAgentIdentity),synthesis)
        val old=records.read(slot)
        require(thread in old || old.size<64) { "Remove a saved team before creating another room." }
        records.save(slot,old+(thread to JSONObject().put("members",JSONArray(room.fingerprints)).put("synthesis",room.synthesis).toString()))
    }
    @Synchronized fun remove(thread:String) {
        checkThread(thread)
        val old=records.read(slot)
        if(thread in old) records.save(slot,old-thread)
    }
}
