package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiProvider
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ChatRoomTeamMemoryUiTest {
    @Test fun lateRoomSaveCannotRestoreOrRemoveNewerSelectionAcrossRecreatedMemory() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val thread=UUID.randomUUID().toString()
        val prefs=context.getSharedPreferences("room-selection-test-$workspace",Context.MODE_PRIVATE)
        val first=ChatAgent("Review",ChatRoute(AiProvider.GROQ,"model-a"))
        val second=ChatAgent("Test",ChatRoute(AiProvider.GROQ,"model-b"))
        val third=second.copy(route=second.route.copy(model="model-c"))
        val previous=ChatRoomTeamMemory(context,workspace)
        val reopened=ChatRoomTeamMemory(context,workspace)
        try {
            val previousSave=previous.beginSelection(prefs,thread)
            val switchToOne=reopened.beginSelection(prefs,thread)
            assertTrue(reopened.finishSelection(prefs,switchToOne,null))
            assertFalse(previous.finishSelection(prefs,previousSave,listOf(first,second),true))
            assertFalse(prefs.getBoolean(roomTeamEnabledKey(thread),false))
            assertNull(reopened.read(thread))

            val earlierRemoval=previous.beginSelection(prefs,thread)
            val latestSave=reopened.beginSelection(prefs,thread)
            assertFalse(prefs.getBoolean(roomTeamEnabledKey(thread),true))
            assertTrue(reopened.finishSelection(prefs,latestSave,listOf(first,third),false))
            assertFalse(previous.finishSelection(prefs,earlierRemoval,null))
            assertTrue(prefs.getBoolean(roomTeamEnabledKey(thread),false))
            val saved=ChatRoomTeamMemory(context,workspace).read(thread)!!
            assertEquals(listOf(first,third),saved.resolve(listOf(first,second,third)))
            assertFalse(saved.synthesis)
            assertFalse(previous.finishSelection(prefs,latestSave,listOf(first,second),true))

            // Invalid selection cannot revive old durable content after the
            // preference receipt has disabled the previous team.
            val invalid=previous.beginSelection(prefs,thread)
            assertTrue(runCatching{previous.finishSelection(prefs,invalid,listOf(first),true)}.isFailure)
            assertFalse(prefs.getBoolean(roomTeamEnabledKey(thread),true))
            assertFalse(previous.finishSelection(prefs,invalid,listOf(first,second),true))
        } finally {
            previous.remove(thread)
            prefs.edit().clear().commit()
        }
    }

    @Test fun deletionReservationRejectsLateWritersWithoutChangingReceiptUntilAccepted() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val thread=UUID.randomUUID().toString()
        val prefs=context.getSharedPreferences("room-delete-selection-test-$workspace",Context.MODE_PRIVATE)
        val first=ChatAgent("Review",ChatRoute(AiProvider.GROQ,"model-a"))
        val second=ChatAgent("Test",ChatRoute(AiProvider.GROQ,"model-b"))
        val original=ChatRoomTeamMemory(context,workspace)
        val reopened=ChatRoomTeamMemory(context,workspace)
        var reservation:RoomTeamSelection?=null
        try {
            assertTrue(original.finishSelection(prefs,original.beginSelection(prefs,thread),listOf(first,second)))
            val blocked=original.reserveDeletion(thread)
            reservation=blocked
            assertTrue(prefs.getBoolean(roomTeamEnabledKey(thread),false))
            assertEquals(listOf(first,second),reopened.read(thread)?.resolve(listOf(first,second)))
            assertTrue(runCatching{reopened.beginSelection(prefs,thread)}.isFailure)
            original.abandonSelection(prefs,blocked)
            reservation=null
            // A paired-checkpoint refusal releases the reservation without
            // disabling or removing the previously selected room.
            assertTrue(prefs.getBoolean(roomTeamEnabledKey(thread),false))
            assertEquals(listOf(first,second),original.read(thread)?.resolve(listOf(first,second)))

            val late=original.beginSelection(prefs,thread)
            val accepted=reopened.reserveDeletion(thread)
            reservation=accepted
            assertFalse(original.finishSelection(prefs,late,listOf(first,second),true))
            reopened.beginDeletion(prefs,accepted)
            assertTrue(reopened.finishSelection(prefs,accepted,null))
            // The deletion reservation remains held through conversation DB deletion.
            assertTrue(runCatching{original.beginSelection(prefs,thread)}.isFailure)
            assertFalse(original.finishSelection(prefs,late,listOf(first,second),true))
            assertNull(reopened.read(thread))
            assertFalse(prefs.getBoolean(roomTeamEnabledKey(thread),true))
            reopened.abandonSelection(prefs,accepted)
            reservation=null
            assertFalse(original.finishSelection(prefs,late,listOf(first,second),true))
        } finally {
            reservation?.let{original.abandonSelection(prefs,it)}
            original.remove(thread)
            prefs.edit().clear().commit()
        }
    }

    @Test fun persistedRoomRestoresOnlyExactConfiguredAgentsAndCanBeRemoved() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val workspace=UUID.randomUUID().toString()
        val thread=UUID.randomUUID().toString()
        val first=ChatAgent("Review",ChatRoute(AiProvider.GROQ,"model-a"),"https://example.invalid/v1")
        val second=ChatAgent("Test",ChatRoute(AiProvider.GROQ,"model-b"))
        val memory=ChatRoomTeamMemory(context,workspace)
        memory.save(thread,listOf(first,second),true)
        val restored=ChatRoomTeamMemory(context,workspace).read(thread)!!
        assertEquals(listOf(first,second),restored.resolve(listOf(second,first)))
        assertTrue(restored.synthesis)
        assertNull(restored.resolve(listOf(first.copy(baseUrl="https://other.invalid/v1"),second)))
        assertNull(ChatRoomTeamMemory(context,workspace+"other").read(thread))
        val persisted=ProjectRecords(context,workspace).read("chat-room-teams").values.joinToString()
        assertFalse(persisted.contains("example.invalid"))
        assertFalse(persisted.contains("model-a"))
        memory.remove(thread)
        assertNull(ChatRoomTeamMemory(context,workspace).read(thread))
    }
}
