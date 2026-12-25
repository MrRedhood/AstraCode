package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class OfflineDroidHeapTest {
    private fun hprof(instances:Int):ByteArray{
        val out=ByteArrayOutputStream()
        val writer=DataOutputStream(out)
        writer.writeBytes("JAVA PROFILE 1.0.3");writer.writeByte(0);writer.writeInt(4);writer.writeLong(0)
        fun record(tag:Int,body:DataOutputStream.()->Unit){
            val buffer=ByteArrayOutputStream();DataOutputStream(buffer).use(body)
            writer.writeByte(tag);writer.writeInt(0);writer.writeInt(buffer.size());writer.write(buffer.toByteArray())
        }
        record(1){writeInt(7);writeBytes("com/example/MainActivity")}
        record(2){writeInt(1);writeInt(16);writeInt(0);writeInt(7)}
        record(0x1c){
            repeat(instances){i->
                writeByte(0x21);writeInt(100+i);writeInt(0);writeInt(16);writeInt(4)
                // Actual instance data is deliberately not interpreted.
                writeInt(0x12345678)
            }
            writeByte(0x23);writeInt(88);writeInt(0);writeInt(3);writeByte(8);write(byteArrayOf(7,8,9))
        }
        record(0x2c) {}
        return out.toByteArray()
    }
    @Test fun readsActualHprofFramingAndComparesCounts(){
        val before=droidHeapHistogram(ByteArrayInputStream(hprof(1)))
        val after=droidHeapHistogram(ByteArrayInputStream(hprof(3)))
        assertEquals(DroidHeapCount(3,12),after.classes["com.example.MainActivity"])
        assertEquals(DroidHeapCount(1,3),after.classes["byte[]"])
        val growth=compareDroidHeaps(before,after).single()
        assertEquals(2,growth.after.instances-growth.before.instances)
        assertEquals(0,after.unresolvedClassCount)
    }
    @Test fun rejectsTruncationAndBadIdWidth(){
        val bytes=hprof(2)
        assertTrue(runCatching{droidHeapHistogram(ByteArrayInputStream(bytes.copyOf(bytes.size-1)))}.isFailure)
        assertTrue(runCatching{droidHeapHistogram(ByteArrayInputStream(bytes.copyOf(bytes.size-9)))}.isFailure)
        val bad=bytes.copyOf();val index="JAVA PROFILE 1.0.3".length+4;bad[index]=7
        assertTrue(runCatching{droidHeapHistogram(ByteArrayInputStream(bad))}.isFailure)
    }

    // Exercise the actual parser with LOAD_CLASS records for a large ART-like
    // class universe. Only a few classes have instance payloads; keep the
    // existing active-class bound separate. Names may occur after loads.
    private fun largeClassLoadHprof(loads:Int):ByteArray{
        val out=ByteArrayOutputStream()
        val writer=DataOutputStream(out)
        writer.writeBytes("JAVA PROFILE 1.0.3");writer.writeByte(0);writer.writeInt(8);writer.writeLong(0)
        fun record(tag:Int,body:DataOutputStream.()->Unit){
            val buffer=ByteArrayOutputStream();DataOutputStream(buffer).use(body)
            writer.writeByte(tag);writer.writeInt(0);writer.writeInt(buffer.size());writer.write(buffer.toByteArray())
        }
        // Include high and low ID bits, not merely 32-bit positive IDs.
        fun classId(i:Int)=Long.MIN_VALUE+1024+i.toLong()*16
        repeat(loads){i->record(2){writeInt(i+1);writeLong(classId(i));writeInt(0);writeLong(7)}}
        // A repeated load at the exact limit must not count as a new ID.
        record(2){writeInt(loads+1);writeLong(classId(loads-1));writeInt(0);writeLong(8)}
        record(1){writeLong(7);writeBytes("com/example/Loaded")}
        record(1){writeLong(8);writeBytes("com/example/Retained")}
        record(0x1c){
            writeByte(0x21);writeLong(100);writeInt(0);writeLong(classId(0));writeInt(4);writeInt(1)
            repeat(2){i->writeByte(0x21);writeLong(101L+i);writeInt(0);writeLong(classId(loads-1));writeInt(4);writeInt(i)}
            writeByte(0x21);writeLong(103);writeInt(0);writeLong(999);writeInt(0)
        }
        record(0x2c){}
        return out.toByteArray()
    }

    @Test fun largeDistinctClassLoadIndexResolvesExact64BitIdsAndLateSymbols(){
        val histogram=droidHeapHistogram(ByteArrayInputStream(largeClassLoadHprof(100_000)))
        assertEquals(DroidHeapCount(1,4),histogram.classes["com.example.Loaded"])
        assertEquals(DroidHeapCount(2,8),histogram.classes["com.example.Retained"])
        assertEquals(4L,histogram.objectRecords)
        assertEquals(1,histogram.unresolvedClassCount)
        assertEquals("Heap class load limit exceeded",runCatching{
            droidHeapHistogram(ByteArrayInputStream(largeClassLoadHprof(100_001)))
        }.exceptionOrNull()?.message)
    }

    @Test fun classLoadIndexHasBoundedPrimitivePayloadAndDuplicateReplacement(){
        val index=HeapClassLoads()
        fun id(i:Int)=Long.MIN_VALUE+1024+i.toLong()*16
        repeat(100_000){i->index[id(i)]=i.toLong()}
        assertEquals(4*1024*1024,index.allocatedPayloadBytes)
        assertEquals(0L,requireNotNull(index[id(0)]))
        assertEquals(99_999L,requireNotNull(index[id(99_999)]))
        index[id(99_999)]=123L
        assertEquals(123L,requireNotNull(index[id(99_999)]))
        assertEquals(4*1024*1024,index.allocatedPayloadBytes)
        assertNull(index[999])
        assertEquals("Heap class load limit exceeded",runCatching{
            index[id(100_000)]=0
        }.exceptionOrNull()?.message)
    }

    @Test fun classLoadIndexRejectsPathologicallyCollidingIds(){
        // Deterministically generate 257 distinct IDs that collide in the
        // initial 1024-slot table. At <50% occupancy the probe limit should
        // reject the hostile cluster, not loop or allocate without bound.
        fun bucket(id:Long):Int{
            var mixed=id
            mixed=(mixed xor (mixed ushr 33)) * -49064778989728563L
            mixed=(mixed xor (mixed ushr 33)) * -4265267296055464877L
            mixed=mixed xor (mixed ushr 33)
            return mixed.toInt() and 1023
        }
        val index=HeapClassLoads()
        var inserted=0;var id=1L
        while(inserted<256 && id<2_000_000L){
            if(bucket(id)==0){index[id]=id;inserted++}
            id++
        }
        assertEquals(256,inserted)
        while(bucket(id)!=0 && id<2_000_000L)id++
        assertTrue(id<2_000_000L)
        assertEquals("Heap class load index probe limit exceeded",runCatching{
            index[id]=id
        }.exceptionOrNull()?.message)
        assertEquals(16*1024,index.allocatedPayloadBytes)
    }

    @Test fun countedClassBoundRemainsIndependentOfClassLoadIndex(){
        val out=ByteArrayOutputStream()
        val writer=DataOutputStream(out)
        writer.writeBytes("JAVA PROFILE 1.0.3");writer.writeByte(0);writer.writeInt(4);writer.writeLong(0)
        val instances=30_001
        writer.writeByte(0x1c);writer.writeInt(0);writer.writeInt(instances*17)
        repeat(instances){i->
            writer.writeByte(0x21);writer.writeInt(i+1);writer.writeInt(0);writer.writeInt(i+40_000);writer.writeInt(0)
        }
        writer.writeByte(0x2c);writer.writeInt(0);writer.writeInt(0)
        assertEquals("Heap class count limit exceeded",runCatching{
            droidHeapHistogram(ByteArrayInputStream(out.toByteArray()))
        }.exceptionOrNull()?.message)
    }
}
