package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class OfflineDocumentationClipboardTest{
    @Test fun restrictsExactOfficialDownloadAndBoundsLocalText(){
        assertNotNull(documentationUrl("https://docs.python.org/3/tutorial/"))
        listOf("https://docs.python.org.evil.example/","https://user@docs.python.org/","http://docs.python.org/","https://docs.python.org:8443/","https://docs.python.org/page?a=token").forEach{assertNull(it,documentationUrl(it))}
        assertEquals("hello",readBoundedDocumentation(ByteArrayInputStream("hello".toByteArray())))
        assertThrows(IllegalArgumentException::class.java){readBoundedDocumentation(ByteArrayInputStream(ByteArray(513*1024)))}
    }
    @Test fun clipboardOptInSensitiveDenialAndErase(){
        assertThrows(IllegalArgumentException::class.java){addLocalClip(LocalClipState(false,emptyList()),"Snippet","val n=1",true)}
        val state=addLocalClip(LocalClipState(true,emptyList()),"Snippet","val n=1",true)
        assertEquals(state,decodeLocalClips(encodeLocalClips(state)))
        assertThrows(IllegalArgumentException::class.java){addLocalClip(state,"Bad","password=secretExample",false)}
        assertEquals(LocalClipState(false,emptyList()),decodeLocalClips(""))
    }
}
