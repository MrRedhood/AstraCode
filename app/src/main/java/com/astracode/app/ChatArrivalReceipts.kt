package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.ActivityRecorder
import com.astracode.connectors.AiStreamEvent
import com.astracode.connectors.AiTokenUsage
import com.astracode.connectors.MessageActivity

/** Identity ticket, not a value-keyed receipt: repeated equal tool results are real separate events. */
internal class ChatArrivalAction(val activity:MessageActivity){
    internal var claimed=false
}

internal data class ChatStreamArrival(val event:AiStreamEvent,val action:ChatArrivalAction?)

/**
 * Keep actual, sanitized provider callback evidence before it enters the cancellable UI
 * channel. The UI claims each action at most once. If Stop cancels the collector with a
 * backlog, reconcile only the still-unclaimed receipts on the caller's dispatcher.
 *
 * There are normally at most 66 unconsumed callbacks (64 buffered, one receiving,
 * one sending). The defensive 100-action cap follows the existing chat activity
 * retention policy. Usage is aggregated as it arrives, independent of presentation.
 * No text delta or private reasoning is retained by this ledger.
 */
internal class ChatArrivalReceipts(initialUsage:AiTokenUsage?=null){
    private val recorder=ActivityRecorder()
    private val pending=ArrayList<ChatArrivalAction>()
    private var total=initialUsage
    private var reported:AiTokenUsage?=null
    private var drained=false

    // Text deltas and status-only events stay on the existing cheap streaming
    // path; only actual receipt/usage callbacks need the ledger's monitor.
    fun observe(event:AiStreamEvent):ChatStreamArrival=when(event){
        is AiStreamEvent.ToolFinished,is AiStreamEvent.Usage->observeReceipt(event)
        is AiStreamEvent.Status->if(event.publicSummary&&event.message.isNotBlank())observeReceipt(event)
            else ChatStreamArrival(event,null)
        is AiStreamEvent.PublicReasoning->if(event.completed&&event.text.isNotBlank())observeReceipt(event)
            else ChatStreamArrival(event,null)
        else->ChatStreamArrival(event,null)
    }

    @Synchronized private fun observeReceipt(event:AiStreamEvent):ChatStreamArrival{
        check(!drained){"Chat receipt stream is closed"}
        val action=recorder.acceptAndRecord(event)?.let{ChatArrivalAction(it)}
        if(action!=null){
            if(pending.size>=100){
                val summary=pending.indexOfFirst{it.activity.kind==ActivityKind.SUMMARY}
                if(summary>=0)pending.removeAt(summary)
                else if(action.activity.kind!=ActivityKind.SUMMARY)pending.removeAt(0)
            }
            if(pending.size<100)pending.add(action)
        }
        if(event is AiStreamEvent.Usage){
            reported=event.usage
            total=total?.plus(event.usage)?:event.usage
        }
        return ChatStreamArrival(event,action)
    }

    fun claim(arrival:ChatStreamArrival):MessageActivity?{
        val action=arrival.action?:return null
        return synchronized(this){
            if(drained||action.claimed)null
            else{
                action.claimed=true
                pending.remove(action)
                action.activity
            }
        }
    }

    @Synchronized fun drain():List<MessageActivity>{
        drained=true
        val remaining=pending.filterNot{it.claimed}.map{action->
            action.claimed=true
            action.activity
        }
        pending.clear()
        return remaining
    }

    @Synchronized fun totalUsage():AiTokenUsage?=total
    @Synchronized fun lastReportedUsage():AiTokenUsage?=reported
}
