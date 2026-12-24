package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class ExplorerCompareTest {
    private fun textComparison(left:String,right:String):ExplorerComparison{
        val a=ExplorerCompareFile("Left.kt",left.toByteArray(Charsets.UTF_8),left,true)
        val b=ExplorerCompareFile("Right.kt",right.toByteArray(Charsets.UTF_8),right,true)
        return ExplorerComparison(a,b,compareLineDiff(left,right),null,false)
    }

    @Test fun exactLineTokensPreserveCrLfEmptyLinesAndNoFinalNewline(){
        val original="one\r\n\r\ntwo\nlast"
        val tokens=compareLines(original)
        assertEquals(listOf("one\r\n","\r\n","two\n","last"),tokens)
        assertEquals(original,tokens.joinToString(""))
        assertTrue(compareLines("").isEmpty())
        assertEquals(listOf("\n"),compareLines("\n"))
    }

    @Test fun independentlySelectedHunksMergeInBothDirections(){
        val left="same\r\nleft one\r\nanchor\nleft two\nend"
        val right="same\r\nright one\r\nanchor\nright two\nend"
        val comparison=textComparison(left,right)
        val hunks=requireNotNull(comparison.text).hunks
        assertEquals(2,hunks.size)
        assertEquals(listOf(1,3),hunks.map{it.leftStart})
        assertEquals("same\r\nright one\r\nanchor\nleft two\nend",comparedMergedText(comparison,ExplorerCompareSide.LEFT,setOf(0)))
        assertEquals("same\r\nright one\r\nanchor\nleft two\nend",comparedMergedText(comparison,ExplorerCompareSide.RIGHT,setOf(1)))
        assertEquals(right,comparedMergedText(comparison,ExplorerCompareSide.LEFT,setOf(0,1)))
        assertEquals(left,comparedMergedText(comparison,ExplorerCompareSide.RIGHT,setOf(0,1)))
        assertTrue(runCatching{comparedMergedText(comparison,ExplorerCompareSide.LEFT,setOf(999))}.isFailure)
    }

    @Test fun insertRemoveAndEofChangesAreExact(){
        val cases=listOf(
            "" to "new\n",
            "before\nremove\nafter" to "before\nafter",
            "line\nlast" to "line\nlast\n",
            "a\na\nb\na\n" to "a\nb\na\na\n",
            "a\n" to "",
            "before\r\n" to "before\n"
        )
        for((left,right) in cases){
            val cmp=textComparison(left,right)
            val ids=requireNotNull(cmp.text).hunks.map{it.id}.toSet()
            assertTrue(ids.isNotEmpty())
            assertEquals(right,comparedMergedText(cmp,ExplorerCompareSide.LEFT,ids))
            assertEquals(left,comparedMergedText(cmp,ExplorerCompareSide.RIGHT,ids))
        }
    }

    @Test fun oversizedDiffAndIncompleteHunkNeverBecomeEditable(){
        val left=(0..1499).joinToString("\n"){"left-$it"}
        val right=(0..1499).joinToString("\n"){"right-$it"}
        val limited=textComparison(left,right)
        assertTrue(requireNotNull(limited.text).limited)
        assertFalse(limited.canMerge(ExplorerCompareSide.LEFT))
        val long=textComparison("a".repeat(300),"b".repeat(300))
        assertFalse(requireNotNull(long.text).hunks.single().selectable)
        assertTrue(runCatching{comparedMergedText(long,ExplorerCompareSide.LEFT,setOf(0))}.isFailure)
    }
}
