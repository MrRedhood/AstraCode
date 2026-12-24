package com.astracode.app

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.CRC32

/** Validate central-directory bounds before ZipFile allocates its index. Only bounded single-disk ZIP32. */
internal fun preflightLocalZip(file:File,maxEntries:Int,maxCentralBytes:Long){
    require(maxEntries in 1..65000&&maxCentralBytes in 1..64L*1024*1024)
    require(file.isFile&&file.length() in 22..256L*1024*1024){"Unsupported ZIP archive size"}
    fun u16(b:ByteArray,at:Int)=((b[at].toInt() and 255)+((b[at+1].toInt() and 255) shl 8))
    fun u32(b:ByteArray,at:Int)=u16(b,at).toLong()+(u16(b,at+2).toLong() shl 16)
    RandomAccessFile(file,"r").use{input->
        val length=input.length()
        val tail=ByteArray(minOf(length,65557L).toInt())
        val start=length-tail.size
        input.seek(start);input.readFully(tail)
        val eocd=(tail.size-22 downTo 0).firstOrNull{i->
            u32(tail,i)==0x06054b50L&&i+22+u16(tail,i+20)==tail.size
        }?:error("Unsupported ZIP end record")
        val disk=u16(tail,eocd+4);val centralDisk=u16(tail,eocd+6)
        val diskCount=u16(tail,eocd+8);val count=u16(tail,eocd+10)
        val size=u32(tail,eocd+12);val offset=u32(tail,eocd+16)
        require(disk==0&&centralDisk==0&&diskCount==count&&count<=maxEntries&&size<=maxCentralBytes&&
            offset<=start+eocd&&size==start+eocd-offset){"ZIP central directory unsupported or too large"}
        input.seek(offset)
        val header=ByteArray(46)
        repeat(count){
            require(input.filePointer+46<=offset+size){"Truncated central directory"}
            input.readFully(header)
            require(u32(header,0)==0x02014b50L){"Invalid central record"}
            val name=u16(header,28);val extra=u16(header,30);val comment=u16(header,32)
            require(name in 1..1024&&u16(header,34)==0&&u32(header,20)!=0xffffffffL&&u32(header,24)!=0xffffffffL&&
                u32(header,42)!=0xffffffffL&&u32(header,42)+30<=offset){"ZIP64, multi-disk or oversized names unsupported"}
            val next=input.filePointer+name+extra+comment
            require(next<=offset+size)
            input.seek(next)
        }
        require(input.filePointer==offset+size){"ZIP central entry counts disagree"}
    }
}
internal fun verifyLocalZipCrc(entry:ZipEntry,bytes:ByteArray){
    require(entry.size==bytes.size.toLong()&&entry.crc>=0)
    val crc=CRC32().apply{update(bytes)}
    require(crc.value==entry.crc){"Archive entry CRC mismatch"}
}

/**
 * Bounds standard single-file DEX IDs and the data consumed by the read-only dexlib2 scan.
 * Not a signature check or verifier; unsupported/malformed inputs remain explicitly partial.
 */
internal fun checkLocalDexBounds(bytes:ByteArray){
    require(bytes.size in 112..16*1024*1024)
    val magic=bytes.copyOfRange(0,8).toString(Charsets.US_ASCII)
    require(magic in setOf("dex\n035\u0000","dex\n037\u0000","dex\n038\u0000","dex\n039\u0000","dex\n040\u0000")){"Unsupported DEX format"}
    fun u32(at:Int):Long{
        require(at>=0&&at<=bytes.size-4){"Invalid DEX offset"}
        return (bytes[at].toLong() and 255L) or ((bytes[at+1].toLong() and 255L) shl 8) or
            ((bytes[at+2].toLong() and 255L) shl 16) or ((bytes[at+3].toLong() and 255L) shl 24)
    }
    fun checkedInt(n:Long):Int{require(n in 0..bytes.size.toLong());return n.toInt()}
    fun section(countAt:Int,width:Int,max:Int):Pair<Int,Int>{
        val count=u32(countAt);val offset=u32(countAt+4)
        require(count<=max)
        if(count==0L){require(offset==0L);return 0 to 0}
        require(offset>=112&&offset%4==0L&&offset+count*width<=bytes.size)
        return count.toInt() to offset.toInt()
    }
    require(u32(32)==bytes.size.toLong()&&u32(36)==112L&&u32(40)==0x12345678L)
    val (stringCount,stringOff)=section(56,4,100000)
    section(64,4,65536)
    val (protoCount,protoOff)=section(72,12,65536)
    val (fieldCount,_)=section(80,8,65536)
    val (methodCount,_)=section(88,8,65536)
    val (classCount,classOff)=section(96,32,20000)
    val dataSize=u32(104);val dataOff=u32(108)
    require(if(dataSize==0L)dataOff==0L else dataOff>=112&&dataOff%4==0L&&dataSize+dataOff==bytes.size.toLong())
    fun dataOffset(n:Long):Int{
        require(dataSize>0&&n>=dataOff&&n<bytes.size);return n.toInt()
    }
    fun uleb(start:Int):Pair<Long,Int>{
        var value=0L;var at=start
        repeat(5){i->
            require(at in bytes.indices)
            val b=bytes[at++].toInt() and 255
            if(i==4)require(b<=15)
            value=value or ((b and 127).toLong() shl (i*7))
            if((b and 128)==0)return value to at
        }
        error("Invalid DEX variable integer")
    }
    val stringOffsets=HashSet<Int>()
    var totalStringBytes=0L
    repeat(stringCount){i->
        val start=dataOffset(u32(stringOff+i*4));require(stringOffsets.add(start)){"Overlapping DEX string IDs"}
        val (chars,first)=uleb(start)
        require(chars<=131072L){"DEX string exceeds inspection limit"}
        var cursor=first
        val maxBytes=chars*3
        while(cursor<bytes.size&&bytes[cursor]!=0.toByte()){
            cursor++
            require(cursor-first<=maxBytes){"Invalid DEX string length"}
        }
        require(cursor<bytes.size){"Unterminated DEX string"}
        totalStringBytes+=cursor-start+1L
        require(totalStringBytes<=bytes.size){"DEX string data overlap exceeds budget"}
    }
    val paramLists=HashSet<Int>();var totalParams=0L
    repeat(protoCount){i->
        val offset=u32(protoOff+i*12+8)
        if(offset!=0L){
            val p=dataOffset(offset);require(p%4==0)
            val n=u32(p)
            require(n<=512&&p+4L+n*2<=bytes.size)
            if(paramLists.add(p)){totalParams+=n;require(totalParams<=1_000_000)}
        }
    }
    val classData=HashSet<Int>();var fields=0L;var methods=0L
    repeat(classCount){i->
        val offset=u32(classOff+i*32+24)
        if(offset==0L)return@repeat
        var cursor=dataOffset(offset)
        require(classData.add(cursor))
        fun next():Long=uleb(cursor).let{(n,end)->cursor=end;n}
        val groups=LongArray(4){next()}
        require(groups.all{it<=65536})
        fields+=groups[0]+groups[1];methods+=groups[2]+groups[3]
        require(fields<=200000&&methods<=150000)
        for(group in 0..3){
            var index=0L
            repeat(groups[group].toInt()){j->
                val diff=next();if(j>0)require(diff>0)
                index+=diff
                require(index<if(group<2)fieldCount.toLong() else methodCount.toLong())
                next() // access flags
                if(group>=2){
                    val code=next()
                    if(code!=0L){
                        val p=dataOffset(code);require(p%4==0&&p<=bytes.size-16)
                        val units=u32(p+12)
                        require(units<=1_800_000L&&p+16L+units*2<=bytes.size)
                    }
                }
            }
        }
    }
}
