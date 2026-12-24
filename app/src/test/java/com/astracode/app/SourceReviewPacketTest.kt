package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SourceReviewPacketTest {
    private fun reconstruct(before:String,hunks:List<SourceReviewHunk>):String{
        val old=sourceReviewLines(before)
        val result=ArrayList<String>()
        var cursor=0
        for(hunk in hunks){
            assertTrue(hunk.oldStart>=cursor)
            result+=old.subList(cursor,hunk.oldStart)
            assertEquals(hunk.newStart,result.size)
            assertEquals(hunk.oldLines,old.subList(hunk.oldStart,hunk.oldStart+hunk.oldLines.size))
            result+=hunk.newLines
            cursor=hunk.oldStart+hunk.oldLines.size
        }
        result+=old.subList(cursor,old.size)
        return result.joinToString("")
    }

    @Test fun separatedChangesRemainCompleteWithoutSendingLargeUnchangedMiddle(){
        val middle=(1..1700).joinToString(""){"unchanged source line $it\n"}
        val before="old entry\n"+middle+"old exit\n"
        val after="new entry\n"+middle+"new exit\n"
        assertTrue(contextUtf8(middle)>REVIEW_PACKET_BYTES)
        val packet=buildSourceReviewPacket(listOf(Revision("src/A.kt",before,after)))
        assertEquals(1,packet.files.size)
        assertEquals(2,packet.hunkCount)
        assertEquals(after,reconstruct(before,packet.files.single().hunks))
        assertEquals(contentId(before.toByteArray(Charsets.UTF_8)),packet.files.single().beforeSha)
        assertEquals(contentId(after.toByteArray(Charsets.UTF_8)),packet.files.single().afterSha)
        assertTrue(packet.wire.contains("- "+JSONObject.quote("old entry\n")))
        assertTrue(packet.wire.contains("+ "+JSONObject.quote("new exit\n")))
        assertFalse(packet.wire.contains("unchanged source line 800"))
        assertTrue(packet.bytes<1000)
        assertEquals(contextUtf8(packet.wire),packet.bytes)
        assertEquals(contentId(packet.wire.toByteArray(Charsets.UTF_8)),packet.sha)
    }

    @Test fun orderedAnchorsAndAmbiguousRepeatedLinesReconstructExactly(){
        val random=Random(431)
        val tokens=listOf("val same\n","blank\r\n","重复\r","🙂\n","\n","end\n")
        repeat(120){
            val old=MutableList(random.nextInt(1,50)){tokens.random(random)}
            val changed=old.toMutableList()
            repeat(random.nextInt(1,14)){
                when(random.nextInt(4)){
                    0->changed.add(random.nextInt(changed.size+1),tokens.random(random))
                    1->if(changed.isNotEmpty())changed.removeAt(random.nextInt(changed.size)) else Unit
                    2->if(changed.isNotEmpty())changed[random.nextInt(changed.size)]=tokens.random(random)
                    3->if(changed.size>1){val a=random.nextInt(changed.size);val b=random.nextInt(changed.size);val item=changed[a];changed[a]=changed[b];changed[b]=item}
                }
            }
            val before=old.joinToString("")+if(it%2==0)"unterminated" else ""
            val after=changed.joinToString("")+if(it%3==0)"unterminated changed" else ""
            val hunks=sourceReviewHunks(sourceReviewLines(before),sourceReviewLines(after))
            assertEquals(after,reconstruct(before,hunks))
        }
    }

    @Test fun exactEscapedUtf8BudgetAndLineEndingChangesAreNotSilentlyDropped(){
        val before="same\r\nold\nlast"
        val after="same\nnew\r\nlast\n"
        val packet=buildSourceReviewPacket(listOf(Revision("K.kt",before,after)))
        assertEquals(after,reconstruct(before,packet.files.single().hunks))
        assertTrue(packet.wire.contains(JSONObject.quote("same\r\n")))
        assertTrue(packet.wire.contains(JSONObject.quote("last\n")))
        assertEquals(packet,buildSourceReviewPacket(listOf(Revision("K.kt",before,after)),packet.bytes))
        assertTrue(runCatching{buildSourceReviewPacket(listOf(Revision("K.kt",before,after)),packet.bytes-1)}.isFailure)
        val escaped=buildSourceReviewPacket(listOf(Revision("T.kt",null,"\t\"🙂".repeat(100))))
        assertEquals(contextUtf8(escaped.wire),escaped.bytes)
        assertTrue(escaped.bytes>contextUtf8("\t\"🙂".repeat(100)))
        assertTrue(runCatching{buildSourceReviewPacket(listOf(Revision("T.kt",null,"界".repeat(5200))))}.isFailure)
        assertTrue(runCatching{buildSourceReviewPacket(listOf(Revision("T.kt",null,"\t".repeat(8000))))}.isFailure)
    }

    @Test fun emptyCreateDeleteAndDeterministicSortedPacketIdentifyEveryPath(){
        val create=Revision("z.kt",null,"")
        val delete=Revision("a.kt","",null)
        val packet=buildSourceReviewPacket(listOf(create,delete))
        assertEquals(listOf("a.kt","z.kt"),packet.files.map{it.path})
        assertNull(packet.files[0].afterSha)
        assertEquals(contentId(byteArrayOf()),packet.files[0].beforeSha)
        assertNull(packet.files[1].beforeSha)
        assertEquals(contentId(byteArrayOf()),packet.files[1].afterSha)
        assertEquals(0,packet.hunkCount)
        assertTrue(packet.wire.contains("File \"z.kt\" · created"))
        assertTrue(packet.wire.contains("File \"a.kt\" · deleted"))
        assertEquals(packet,buildSourceReviewPacket(listOf(delete,create)))
        assertTrue(runCatching{buildSourceReviewPacket(listOf(create,create))}.isFailure)
        assertTrue(buildSourceReviewPacket(emptyList()).wire.contains("not proof"))
    }

    @Test fun secretBearingWholeVersionsAreWithheldBeforeAnyWirePacket(){
        val synthetic="sk-"+"A".repeat(28)
        val error=runCatching{buildSourceReviewPacket(listOf(Revision("A.kt","const value = \"$synthetic\"\nold","const value = \"$synthetic\"\nnew")))}.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message.orEmpty().contains("protected source evidence"))
        assertFalse(error.message.orEmpty().contains(synthetic))
    }

    @Test fun checkpointAndSourceFingerprintTieReviewToActualFullEligibleSnapshot(){
        val checkpoint=mapOf("@time" to "1","A.kt" to "old","Unused.kt" to "unchanged")
        val now=mapOf("A.kt" to "new","Unused.kt" to "unchanged","Extra.kt" to "added")
        val review=buildReviewSnapshot(checkpoint,now)
        assertEquals(sourceFingerprint(now),review.sourceId)
        assertEquals(listOf("A.kt","Extra.kt"),review.packet.files.map{it.path})
        assertFalse(review.packet.wire.contains("Unused.kt"))
        val drift=buildReviewSnapshot(checkpoint,now+("Unused.kt" to "changed"))
        assertNotEquals(review.sourceId,drift.sourceId)
        assertNotEquals(review.packet.sha,drift.packet.sha)
        assertTrue(runCatching{buildReviewSnapshot(checkpoint+("@paths" to "A.kt"),now)}.isFailure)
        assertTrue(runCatching{buildReviewSnapshot(checkpoint-"@time",now)}.isFailure)
    }
}
