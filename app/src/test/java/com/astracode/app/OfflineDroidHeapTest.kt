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
}
