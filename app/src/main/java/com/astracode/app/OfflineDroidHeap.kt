package com.astracode.app

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.EOFException

internal data class DroidHeapCount(val instances:Long,val payloadBytes:Long)
internal data class DroidHeapHistogram(val classes:Map<String,DroidHeapCount>,val objectRecords:Long,val unresolvedClassCount:Int)
internal data class DroidHeapGrowth(val klass:String,val before:DroidHeapCount,val after:DroidHeapCount)
private class HeapReader(input:InputStream,private val cancel:()->Unit){
    private val data=DataInputStream(BufferedInputStream(input,32768))
    var pos=0L;private set
    private val limit=128L*1024*1024
    private val buffer=ByteArray(8192)
    fun next():Int?{
        cancel()
        val n=data.read()
        if(n<0)return null
        pos++;require(pos<=limit){"Heap dump exceeds 128 MiB"}
        return n
    }
    fun byte():Int=next()?:throw EOFException("Truncated heap dump")
    fun short():Int=(byte() shl 8)+byte()
    fun unsigned():Long=(byte().toLong() shl 24)+(byte().toLong() shl 16)+(byte().toLong() shl 8)+byte()
    fun id(size:Int):Long{
        var value=0L
        repeat(size){value=(value shl 8) or byte().toLong()}
        return value
    }
    fun skip(n:Long){
        require(n>=0&&n<=limit-pos){"Heap record exceeds size limit"}
        var remaining=n
        while(remaining>0){
            cancel()
            val count=data.read(buffer,0,minOf(remaining,buffer.size.toLong()).toInt())
            if(count<=0)throw EOFException("Truncated heap record")
            pos+=count;remaining-=count
        }
    }
    fun text(n:Int):String{
        require(n in 0..512)
        val bytes=ByteArray(n)
        repeat(n){bytes[it]=byte().toByte()}
        return bytes.toString(Charsets.UTF_8)
    }
}

private const val HEAP_CLASS_LOAD_LIMIT=100000

/**
 * LOAD_CLASS includes classes without any counted instances or arrays. Large
 * ART processes can legitimately load more than the 30,000 counted classes
 * bound. Keep the separate name-ID index compact instead of increasing the
 * boxed HashMap budget: up to 262,144 primitive slots (4 MiB retained primitive payload, 6 MiB
 * live briefly during growth). Repeated LOAD_CLASS IDs replace the same entry.
 * Bounded probes reject pathological input rather than doing unbounded work.
 */
internal class HeapClassLoads{
    private var ids=LongArray(1024)
    private var names=LongArray(1024)
    private var size=0
    private var hasZero=false
    private var zeroName=0L
    // Primitive payload only; excludes the small JVM array/object headers.
    internal val allocatedPayloadBytes:Int get()=(ids.size+names.size)*Long.SIZE_BYTES

    private fun slot(keys:LongArray,id:Long):Int{
        // Mix all 64 bits, including aligned ART heap addresses and high bits.
        var mixed=id
        mixed=(mixed xor (mixed ushr 33)) * -49064778989728563L
        mixed=(mixed xor (mixed ushr 33)) * -4265267296055464877L
        mixed=mixed xor (mixed ushr 33)
        val mask=keys.size-1
        var at=mixed.toInt() and mask
        repeat(256){
            if(keys[at]==0L||keys[at]==id)return at
            at=(at+1) and mask
        }
        error("Heap class load index probe limit exceeded")
    }

    operator fun set(id:Long,name:Long){
        // Zero is normally a null HPROF ID. Preserve the existing treatment
        // even for such input without using zero as an occupied array slot.
        if(id==0L){
            if(!hasZero){require(size<HEAP_CLASS_LOAD_LIMIT){"Heap class load limit exceeded"};size++}
            hasZero=true;zeroName=name
            return
        }
        var at=slot(ids,id)
        if(ids[at]==id){names[at]=name;return}
        require(size<HEAP_CLASS_LOAD_LIMIT){"Heap class load limit exceeded"}
        if(size+1>ids.size/2){
            check(ids.size<262144){"Heap class load index capacity exceeded"}
            val nextIds=LongArray(ids.size*2)
            val nextNames=LongArray(nextIds.size)
            for(i in ids.indices){
                val previous=ids[i]
                if(previous!=0L){
                    val next=slot(nextIds,previous)
                    nextIds[next]=previous;nextNames[next]=names[i]
                }
            }
            ids=nextIds;names=nextNames
            at=slot(ids,id)
        }
        ids[at]=id;names[at]=name;size++
    }

    operator fun get(id:Long):Long?{
        if(id==0L)return if(hasZero)zeroName else null
        val at=slot(ids,id)
        return if(ids[at]==id)names[at] else null
    }
}

private fun heapTypeBytes(type:Int,idSize:Int)=when(type){
    2->idSize
    4,8->1
    5,9->2
    6,10->4
    7,11->8
    else->error("Unsupported HPROF value type")
}
private fun plausibleHeapClass(name:String)=name.matches(Regex("""[A-Za-z0-9_.$/\[;<>-]{1,240}"""))&&
    (name.contains('/')||name.contains('.')||name.startsWith("[")||name.startsWith("L"))&&
    cleaned(name)==name
/** Reads class symbols and bounded shallow payload sizes only. Object contents are skipped, never decoded. */
internal fun droidHeapHistogram(input:InputStream,check:()->Unit={}):DroidHeapHistogram{
    val r=HeapReader(input,check)
    val magic=buildString{
        while(true){val b=r.byte();if(b==0)break;require(length<40);append(b.toChar())}
    }
    require(magic in setOf("JAVA PROFILE 1.0","JAVA PROFILE 1.0.1","JAVA PROFILE 1.0.2","JAVA PROFILE 1.0.3")){"Unsupported HPROF format"}
    val idSize=r.unsigned().toInt();require(idSize==4||idSize==8)
    r.skip(8)
    val strings=HashMap<Long,String>()
    val classNames=HeapClassLoads()
    val counts=HashMap<Long,DroidHeapCount>()
    val primitive=HashMap<String,DroidHeapCount>()
    var totalObjects=0L;var segments=0
    var single=false;var segmented=false;var ended=false
    fun increment(map:MutableMap<Long,DroidHeapCount>,key:Long,bytes:Long){
        require(totalObjects<3_000_000&&bytes>=0)
        totalObjects++
        if(key !in map)require(map.size<30000){"Heap class count limit exceeded"}
        val old=map[key]?:DroidHeapCount(0,0)
        map[key]=DroidHeapCount(old.instances+1,old.payloadBytes+bytes)
    }
    fun addPrimitive(key:String,bytes:Long){
        require(totalObjects<3_000_000)
        totalObjects++
        val old=primitive[key]?:DroidHeapCount(0,0)
        primitive[key]=DroidHeapCount(old.instances+1,old.payloadBytes+bytes)
    }
    fun readHeap(end:Long){
        segments++
        require(segments<=100000)
        while(r.pos<end){
            when(val tag=r.byte()){
                0xff,0x05,0x07,0x89,0x8a,0x8b,0x8c,0x8d,0x90->r.skip(idSize.toLong())
                0x01->r.skip(idSize.toLong()*2)
                0x02,0x03,0x08,0x8e->r.skip(idSize.toLong()+8)
                0x04,0x06->r.skip(idSize.toLong()+4)
                0xfe->r.skip(idSize.toLong()+4)
                0x20->{
                    r.skip(idSize.toLong()*7+8)
                    repeat(r.short()){r.skip(2);r.skip(heapTypeBytes(r.byte(),idSize).toLong())}
                    repeat(r.short()){r.skip(idSize.toLong());r.skip(heapTypeBytes(r.byte(),idSize).toLong())}
                    repeat(r.short()){r.skip(idSize.toLong());heapTypeBytes(r.byte(),idSize)}
                }
                0x21->{
                    r.skip(idSize.toLong()+4)
                    val clazz=r.id(idSize);val bytes=r.unsigned()
                    require(bytes<=end-r.pos){"Instance payload exceeds segment"}
                    r.skip(bytes);increment(counts,clazz,bytes)
                }
                0x22->{
                    r.skip(idSize.toLong()+4)
                    val n=r.unsigned();val clazz=r.id(idSize)
                    val bytes=n*idSize;require(bytes<=end-r.pos){"Object array exceeds segment"}
                    r.skip(bytes);increment(counts,clazz,bytes)
                }
                0xc3->error("Primitive array data omitted; cannot measure payload")
                0x23->{
                    r.skip(idSize.toLong()+4)
                    val n=r.unsigned();val type=r.byte();require(type!=2)
                    val bytes=n*heapTypeBytes(type,idSize)
                    require(bytes<=end-r.pos){"Primitive array exceeds segment"};r.skip(bytes)
                    val key=when(type){4->"boolean[]";5->"char[]";6->"float[]";7->"double[]";8->"byte[]";9->"short[]";10->"int[]";else->"long[]"}
                    addPrimitive(key,bytes)
                }
                else->error("Unsupported heap subrecord 0x"+tag.toString(16))
            }
            require(r.pos<=end){"Heap segment length mismatch"}
        }
    }
    while(true){
        val tag=r.next()?:break
        r.skip(4)
        val length=r.unsigned()
        require(length<=128L*1024*1024-r.pos)
        val end=r.pos+length
        when(tag){
            0x01->{
                require(length>=idSize);val id=r.id(idSize);val n=(length-idSize).toInt()
                if(n<=240){
                    val value=r.text(n)
                    if(plausibleHeapClass(value)){
                        if(id !in strings)require(strings.size<100000){"Heap symbol limit exceeded"}
                        strings[id]=value
                    }
                }else r.skip(n.toLong())
            }
            0x02->{
                require(length==8L+2*idSize)
                r.skip(4);val id=r.id(idSize);r.skip(4);val name=r.id(idSize)
                classNames[id]=name
            }
            0x0c->{require(!single&&!segmented);single=true;readHeap(end)}
            0x1c->{require(!single&&!ended);segmented=true;readHeap(end)}
            0x2c->{require(segmented&&!ended&&length==0L);ended=true}
            else->r.skip(length)
        }
        require(r.pos==end){"HPROF record length mismatch"}
    }
    require((single&&!segmented)||(segmented&&ended)){"Incomplete segmented HPROF dump"}
    require(segments>0&&totalObjects>0){"No supported heap object records"}
    val result=primitive.toMutableMap()
    var unresolved=0
    counts.forEach{(id,stat)->
        val className=classNames[id]?.let{strings[it]}
        if(className==null)unresolved++
        else{
            val name=className.replace('/','.')
            val old=result[name]?:DroidHeapCount(0,0)
            result[name]=DroidHeapCount(old.instances+stat.instances,old.payloadBytes+stat.payloadBytes)
        }
    }
    return DroidHeapHistogram(result,totalObjects,unresolved)
}
internal fun compareDroidHeaps(before:DroidHeapHistogram,after:DroidHeapHistogram):List<DroidHeapGrowth>{
    return after.classes.mapNotNull{(name,last)->
        val first=before.classes[name]?:DroidHeapCount(0,0)
        if(last.instances>first.instances||last.payloadBytes>first.payloadBytes)DroidHeapGrowth(name,first,last)else null
    }.sortedWith(compareByDescending<DroidHeapGrowth>{it.after.instances-it.before.instances}.thenByDescending{it.after.payloadBytes-it.before.payloadBytes}.thenBy{it.klass}).take(500)
}
