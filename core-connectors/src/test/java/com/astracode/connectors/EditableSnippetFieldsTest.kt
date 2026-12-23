package com.astracode.connectors
import kotlin.test.*
class EditableSnippetFieldsTest{
    @Test fun numericFieldsAndRepeatedPlaceholderHaveExactRanges(){
        val snippet=Snippet("Pair","pair","val ${'$'}{1:name} = ${'$'}{2:value}; print(${'$'}1)${'$'}0")
        val expanded=snippet.expandSlots("")
        assertEquals("val name = value; print(name)",expanded.text)
        assertEquals(listOf(1,2,0),expanded.slots.map{it.number})
        assertEquals(listOf("name","name"),expanded.slots.first().ranges.map{expanded.text.substring(it.first,it.last+1)})
        assertEquals(expanded.text.length,expanded.slots.last().ranges.single().first)
    }
}
