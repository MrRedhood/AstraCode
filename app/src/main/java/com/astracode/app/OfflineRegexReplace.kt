package com.astracode.app

import java.util.regex.Pattern

/** Java regex with shared character-access budget, bounded input/output and explicit capture replacement. */
internal object OfflineRegexReplace {
    private const val ACCESS_LIMIT = 1_500_000
    private const val MAX_MATCHES = 10000
    private const val MAX_CHARS = 160000
    private class Guard(val source:String,val left:Int=0,val right:Int=source.length,val budget:IntArray=intArrayOf(ACCESS_LIMIT)):CharSequence {
        override val length get()=right-left
        override fun get(index:Int):Char {
            require(index in 0 until length)
            check(--budget[0]>=0){"Regex exceeded the local evaluation budget"}
            return source[left+index]
        }
        override fun subSequence(startIndex:Int,endIndex:Int):CharSequence {
            require(startIndex in 0..length && endIndex in startIndex..length)
            return Guard(source,left+startIndex,left+endIndex,budget)
        }
        override fun toString():String = source.substring(left,right)
    }
    data class Result(val output:String,val matches:Int)
    fun replace(source:String,expression:String,replacement:String,ignoreCase:Boolean=false):Result {
        require(source.length<=MAX_CHARS && expression.length in 1..200 && replacement.length<=2000)
        val flags=if(ignoreCase)Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
        val pattern=Pattern.compile(expression,flags)
        val result=StringBuffer()
        try {
            val matcher=pattern.matcher(Guard(source))
            var count=0
            while(matcher.find()) {
                require(++count<=MAX_MATCHES){"Too many regex matches; narrow the pattern"}
                // Splitting a surrogate pair could generate an invalid UTF-16 buffer.
                require(!splitsSurrogatePair(source,matcher.start()) && !splitsSurrogatePair(source,matcher.end())){"Pattern splits a Unicode code point"}
                matcher.appendReplacement(result,replacement)
                require(result.length<=524288){"Replacement exceeds source safety limit"}
            }
            matcher.appendTail(result)
            require(result.length<=524288 && result.toString().toByteArray().size<=524288){"Replacement exceeds 512 KiB"}
            val output=result.toString()
            // Reject malformed UTF-16 caused by a capture or replacement.
            var i=0
            while(i<output.length){
                val char=output[i++]
                if(Character.isHighSurrogate(char)){require(i<output.length && Character.isLowSurrogate(output[i++]));continue}
                require(!Character.isLowSurrogate(char))
            }
            return Result(output,count)
        } catch (overflow:StackOverflowError) {
            throw IllegalArgumentException("Regex nesting exceeds safe local execution")
        }
    }
}
