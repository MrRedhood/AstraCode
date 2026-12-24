package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AstraLinkTest{
    @Test fun localEndpointExactOriginAndHostileCandidates(){
        assertEquals("http://127.0.0.1:3000/demo",astraLocalEndpoint("http://localhost:3000/demo")?.toASCIIString())
        val local=astraLocalEndpoint("http://127.0.0.1:3000")!!
        assertTrue(sameAstraLocalEndpoint(local,"http://localhost:3000/a"))
        assertFalse(sameAstraLocalEndpoint(local,"http://127.0.0.1:3001/a"))
        listOf("http://127.0.0.1.attacker.test:3000/","http://u@127.0.0.1:3000","https://127.0.0.1:3000","http://127.0.0.1:80","file:///data/private").forEach{assertNull(it,astraLocalEndpoint(it))}
        assertEquals(listOf(AstraLink.LocalUrl("http://127.0.0.1:3000/")),astraTerminalLocalLinks("ready at http://localhost:3000/"))
    }
    @Test fun typedNavigationRejectsUnsafeFilesAndExecutableDrafts(){
        assertTrue(astraValidLink(AstraLink.Source("src/Main.kt",4)))
        assertFalse(astraValidLink(AstraLink.Source("../Main.kt",4)))
        assertFalse(astraValidLink(AstraLink.Source("src/Main.kt",0)))
        assertFalse(astraValidLink(AstraLink.File("private.jks")))
        assertTrue(astraValidLink(AstraLink.CommandDraft("git status")))
        assertFalse(astraValidLink(AstraLink.CommandDraft("git status; rm -rf x")))
    }
}
