package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class OfflineThreeWayTest {
    @Test fun disjointEditsMergeAndOverlappingEditsNeedManual(){
        val base="a\nb\nc\nd\n"
        assertEquals("A\nb\nc\nD\n",OfflineThreeWay.merge(base,"A\nb\nc\nd\n","a\nb\nc\nD\n"))
        assertNull(OfflineThreeWay.merge(base,"A\nb\nc\nd\n","Z\nb\nc\nd\n"))
        assertEquals(base,OfflineThreeWay.merge(base,base,base))
    }
}
