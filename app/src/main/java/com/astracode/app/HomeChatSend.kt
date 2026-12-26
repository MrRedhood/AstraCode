package com.astracode.app

import java.util.concurrent.atomic.AtomicBoolean

/** Home's explicit selection is visible in the editable draft, not hidden
 * context. Build and Generate send exactly the requested prompt; Debug retains
 * the existing intentional mode prefix. */
internal fun homeModePrompt(mode:String,text:String):String =
    (if(mode=="Debug")"Help me debug this.\n"else "")+text

internal data class PreparedHomePrompt(val text:String,val needsReview:Boolean)

/** An old saved/live composer may contain private unrelated text. Preserve it
 * intact and require manual review rather than silently sending both drafts. */
internal fun prepareHomePrompt(mode:String,request:String,previous:String):PreparedHomePrompt {
    val prompt=homeModePrompt(mode,request)
    return if(previous.isEmpty())PreparedHomePrompt(prompt,false)
    else PreparedHomePrompt(previous+"\n"+prompt,true)
}

/** A short-lived in-memory intent issued by one explicit Home click. It is not
 * serialized or put in recovery records: Activity recreation restores drafts,
 * never an authorization to automatically resend them. */
internal class HomeChatSend(
    val workspace:String,
    val thread:String?,
    private val owner:ChatDrafts,
    val route:ChatRoute,
    private val baseUrl:String,
    val planning:Boolean,
    private val prompt:String,
    private val attachments:List<ChatFile>,
    val needsReview:Boolean,
    val permissions:ChatPermissions=ChatPermissions(),
    val tools:Set<String>?=null,
){
    private val claimed=AtomicBoolean(false)
    fun claim():Boolean=claimed.compareAndSet(false,true)
    fun matches(workspace:String,thread:String?,owner:ChatDrafts,route:ChatRoute,baseUrl:String,planning:Boolean):Boolean =
        this.workspace==workspace&&this.thread==thread&&this.owner===owner&&this.route==route&&
            this.baseUrl==baseUrl&&this.planning==planning&&owner.current==thread&&
            owner.slotSnapshot(thread)==(prompt to attachments)
}
