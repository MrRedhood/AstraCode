package com.astracode.app

import java.nio.file.Files
import java.util.ArrayDeque
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class AcpClientTest {
    @Test fun v1HandshakeReadOnlySessionRejectsExternalMutationAndStreamsAgentMessage() {
        val queue=ArrayDeque<JSONObject>();val replies=mutableMapOf<Int,JSONObject>()
        val wire=object:AcpWire {
            override fun send(message:JSONObject) {
                val method=message.optString("method")
                val id=message.optInt("id")
                fun result(value:JSONObject)=JSONObject().put("jsonrpc","2.0").put("id",id).put("result",value)
                fun request(number:Int,method:String,params:JSONObject)=JSONObject().put("jsonrpc","2.0").put("id",number).put("method",method).put("params",params.put("sessionId","session-1"))
                when(method){
                    "initialize"->queue+=result(JSONObject().put("protocolVersion",1))
                    "session/new"->queue+=result(JSONObject().put("sessionId","session-1"))
                    "session/prompt"->{
                        queue+=request(81,"fs/read_text_file",JSONObject().put("path","/scratch/A.kt"))
                        queue+=request(82,"fs/read_text_file",JSONObject().put("path","/other/private.txt"))
                        queue+=request(83,"fs/write_text_file",JSONObject().put("path","/scratch/A.kt").put("content","modified"))
                        queue+=request(84,"session/request_permission",JSONObject().put("options",JSONArray()
                            .put(JSONObject().put("optionId","allow").put("kind","allow_once"))
                            .put(JSONObject().put("optionId","deny").put("kind","reject_once"))))
                        queue+=JSONObject("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"session-1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Review complete"}}}}""")
                        queue+=result(JSONObject().put("stopReason","end_turn"))
                    }
                    else->replies[id]=message
                }
            }
            override fun receive()=queue.removeFirst()
            override fun close(){}
        }
        val answer=AcpV1Client(wire,mapOf("/scratch/A.kt" to "safe fixture")).prompt("/scratch","Review")
        assertEquals("Review complete",answer.text);assertEquals("end_turn",answer.stop)
        assertEquals("safe fixture",replies.getValue(81).getJSONObject("result").getString("content"))
        assertTrue(replies.getValue(82).has("error"));assertTrue(replies.getValue(83).has("error"))
        assertEquals("deny",replies.getValue(84).getJSONObject("result").getJSONObject("outcome").getString("optionId"))
    }
    @Test fun realStdioWireAndScratchCleanupNeverFollowSymlink() {
        val process=ProcessBuilder("/bin/sh","-c","read line; printf '%s\\n' '{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}'").start()
        AcpProcessWire(process).use{wire->
            wire.send(JSONObject().put("jsonrpc","2.0").put("id",1).put("method","ping"))
            assertEquals(1,wire.receive().getInt("id"))
        }
        val root=Files.createTempDirectory("acp-root-")
        val outside=Files.createTempDirectory("acp-outside-")
        try {
            Files.write(outside.resolve("keep"),byteArrayOf(1))
            Files.createSymbolicLink(root.resolve("outside"),outside)
            deleteAcpScratch(root.toFile())
            assertFalse(Files.exists(root))
            assertTrue(Files.exists(outside.resolve("keep")))
        }finally{root.toFile().deleteRecursively();outside.toFile().deleteRecursively()}
    }
}
