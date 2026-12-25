package com.astracode.app

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal fun roomTeamEnabledKey(thread:String) = "chat-room-team-enabled-" + thread
private fun roomTeamRevisionKey(thread:String) = roomTeamEnabledKey(thread)+"-revision"

// Protect the preference receipt separately from slow encrypted record IO.
// A later selection can invalidate a started write without waiting for disk;
// the old write may finish, but cannot publish itself as the selected team.
private val roomTeamReceiptLock=Any()
private val roomTeamMutationLock=Any()
// Process-only reservation: a recreated chat cannot persist another room
// for an exact thread while its confirmed deletion is in progress.
private val roomTeamDeletions=mutableMapOf<Pair<String,String>,String>()
internal data class RoomTeamSelection(val workspace:String,val thread:String,val revision:String)

internal fun roomAgentIdentity(agent: ChatAgent): String {
    require(agent.route.cli == null && agent.route.model.isNotBlank()) { "Only configured API agents can be saved in a room." }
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
internal class ChatRoomTeamMemory(context:Context,private val workspace:String) {
    private val records=ProjectRecords(context,workspace)
    private val slot="chat-room-teams"
    private fun checkThread(thread:String) { require(thread.matches(Regex("[A-Za-z0-9_-]{1,100}"))) }
    fun beginSelection(preferences:SharedPreferences,thread:String):RoomTeamSelection {
        checkThread(thread)
        val selected=RoomTeamSelection(workspace,thread,UUID.randomUUID().toString())
        synchronized(roomTeamReceiptLock){
            check((workspace to thread) !in roomTeamDeletions){"Conversation deletion is in progress."}
            preferences.edit().putString(roomTeamRevisionKey(thread),selected.revision)
                .putBoolean(roomTeamEnabledKey(thread),false).apply()
        }
        return selected
    }

    fun reserveDeletion(thread:String):RoomTeamSelection {
        checkThread(thread)
        val selected=RoomTeamSelection(workspace,thread,UUID.randomUUID().toString())
        synchronized(roomTeamReceiptLock){
            val key=workspace to thread
            check(key !in roomTeamDeletions){"Conversation deletion is already in progress."}
            roomTeamDeletions[key]=selected.revision
        }
        return selected
    }

    /** Don't disable the previous receipt until paired-checkpoint recovery has
     * accepted the confirmed deletion. Reserve first to exclude new writers. */
    fun beginDeletion(preferences:SharedPreferences,selection:RoomTeamSelection){
        require(selection.workspace==workspace)
        val thread=selection.thread
        synchronized(roomTeamReceiptLock){
            check(roomTeamDeletions[workspace to thread]==selection.revision){"Conversation deletion changed."}
            preferences.edit().putString(roomTeamRevisionKey(thread),selection.revision)
                .putBoolean(roomTeamEnabledKey(thread),false).apply()
        }
    }

    fun abandonSelection(preferences:SharedPreferences,selection:RoomTeamSelection){
        if(selection.workspace!=workspace)return
        val thread=selection.thread
        synchronized(roomTeamReceiptLock){
            if(preferences.getString(roomTeamRevisionKey(thread),null)==selection.revision)
                preferences.edit().remove(roomTeamRevisionKey(thread))
                    .putBoolean(roomTeamEnabledKey(thread),false).apply()
            if(roomTeamDeletions[workspace to thread]==selection.revision)
                roomTeamDeletions.remove(workspace to thread)
        }
    }

    /** Run on IO. A stale completion must neither enable a prior team nor
     * remove a newer record. Only the exact current revision can publish. */
    fun finishSelection(
        preferences:SharedPreferences,selection:RoomTeamSelection,
        agents:List<ChatAgent>?,synthesis:Boolean=false,
    ):Boolean=synchronized(roomTeamMutationLock){
        require(selection.workspace==workspace){ "Room selection belongs to another project." }
        val thread=selection.thread
        checkThread(thread)
        fun current()=preferences.getString(roomTeamRevisionKey(thread),null)==selection.revision&&
            roomTeamDeletions[workspace to thread].let{it==null||it==selection.revision}
        if(!synchronized(roomTeamReceiptLock){
                current()&&(roomTeamDeletions[workspace to thread]==null||agents==null)
            })return@synchronized false
        try{
            if(agents==null)remove(thread) else save(thread,agents,synthesis)
            synchronized(roomTeamReceiptLock){
                if(!current())false
                else{
                    if(!preferences.edit().remove(roomTeamRevisionKey(thread))
                            .putBoolean(roomTeamEnabledKey(thread),agents!=null).commit()){
                        preferences.edit().putBoolean(roomTeamEnabledKey(thread),false).apply()
                        error("Could not save room team selection.")
                    }
                    true
                }
            }
        }catch(error:Exception){
            synchronized(roomTeamReceiptLock){
                if(current())preferences.edit().remove(roomTeamRevisionKey(thread))
                    .putBoolean(roomTeamEnabledKey(thread),false).apply()
            }
            throw error
        }
    }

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
