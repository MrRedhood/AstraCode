package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class LocalMcpStdioTransportTest {
    @Test fun realChildProcessDiscoversCallsAndCloses()=runBlocking {
        val fixture="""
import sys, json
for line in sys.stdin:
    m=json.loads(line)
    if 'id' not in m: continue
    method=m['method']
    if method=='initialize':
        r={'protocolVersion':'2025-11-25','capabilities':{'tools':{},'resources':{},'prompts':{}}}
    elif method=='tools/list':
        r={'tools':[{'name':'echo','description':'Echo reviewed input','inputSchema':{'type':'object','additionalProperties':False,'required':['text'],'properties':{'text':{'type':'string'}}}}]}
    elif method=='tools/call':
        print(json.dumps({'jsonrpc':'2.0','id':'ping','method':'ping'}),flush=True)
        pong=json.loads(sys.stdin.readline())
        assert pong['id']=='ping' and pong['result']=={}
        r={'content':[{'type':'text','text':m['params']['arguments']['text']}]}
    elif method=='resources/list':
        r={'resources':[{'uri':'fixture://read','name':'read'}]}
    elif method=='resources/read':
        r={'contents':[{'uri':'fixture://read','text':'local fixture'}]}
    elif method=='prompts/list':
        r={'prompts':[{'name':'fixture','description':'fixture'}]}
    elif method=='prompts/get':
        r={'messages':[{'role':'user','content':{'type':'text','text':'reference'}}]}
    else: raise RuntimeError(method)
    print(json.dumps({'jsonrpc':'2.0','id':m['id'],'result':r}),flush=True)
        """.trimIndent()
        val process=ProcessBuilder("python3","-u","-c",fixture).start()
        val transport=LocalMcpStdioTransport(process)
        try{
            val client=McpConnection.connectLocal("Local fixture",transport)
            assertTrue(client.local);assertEquals("Local fixture",client.destinationLabel)
            val tool=parseMcpTool(client.list("tools/list","tools").single())
            val result=client.callTool(tool,"""{"text":"verified echo"}""")
            assertTrue(result.ok);assertTrue(result.text.contains("verified echo"))
            assertEquals("fixture://read",client.list("resources/list","resources").single().getString("uri"))
            assertTrue(client.readResource("fixture://read").contains("local fixture"))
            assertEquals("fixture",client.list("prompts/list","prompts").single().getString("name"))
            assertTrue(client.getPrompt("fixture","{}").contains("reference"))
            client.closeSession()
            assertTrue(process.waitFor(3,TimeUnit.SECONDS));assertFalse(process.isAlive)
        }finally{transport.close()}
    }
    @Test fun localCommandRejectsTraversalAndNonStringArguments(){
        assertEquals(listOf("two words","--flag"),parseLocalMcpArgs("""["two words","--flag"]"""))
        assertTrue(runCatching{parseLocalMcpArgs("[1]")}.isFailure)
        assertTrue(runCatching{LocalMcpCommand("python","../escape.py",emptyList())}.isFailure)
        assertTrue(runCatching{LocalMcpCommand("sh","start.sh",emptyList())}.isFailure)
    }
}
