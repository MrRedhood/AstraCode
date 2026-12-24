package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ClipboardSensitiveInputTest{
    @Test fun controlAndMultilineAssignmentsDenied(){
        assertTrue(localClipSensitive("pass\u202eword=hidden"))
        assertTrue(localClipSensitive("token\u001b[31m=hidden"))
        assertTrue(localClipSensitive("PASSWORD:\nsecret"))
        val enabled=LocalClipState(true,emptyList())
        assertThrows(IllegalArgumentException::class.java){addLocalClip(enabled,"password=hidden","safe",true)}
        assertEquals("val result = 1\n",addLocalClip(enabled,"Code","val result = 1\n",true).items.single().text)
    }
}
