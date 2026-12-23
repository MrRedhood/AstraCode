package com.astracode.app

internal object OfflineThreeWay {
    private data class Edit(val start:Int,val end:Int,val replacement:List<String>)
    private fun delta(base:List<String>,other:List<String>):Edit {
        var first=0
        while(first<minOf(base.size,other.size)&&base[first]==other[first])first++
        var suffix=0
        while(suffix<minOf(base.size-first,other.size-first)&&base[base.lastIndex-suffix]==other[other.lastIndex-suffix])suffix++
        return Edit(first,base.size-suffix,other.subList(first,other.size-suffix))
    }
    /** Safe limited auto merge of one contiguous change per side; otherwise manual resolution. */
    fun merge(base:String,local:String,incoming:String):String?{
        require(listOf(base,local,incoming).all{it.length<=160000&&'\r' !in it})
        if(local==incoming)return local
        if(local==base)return incoming
        if(incoming==base)return local
        val lines=base.split('\n')
        val a=delta(lines,local.split('\n'));val b=delta(lines,incoming.split('\n'))
        val first=if(a.start<=b.start)a else b;val last=if(first===a)b else a
        if(first.end>last.start || (first.end==last.start && (first.start==first.end||last.start==last.end)))return null
        val out=lines.toMutableList()
        for(edit in listOf(last,first)){
            out.subList(edit.start,edit.end).clear();out.addAll(edit.start,edit.replacement)
        }
        return out.joinToString("\n").also{require(it.toByteArray().size<=524288)}
    }
}
