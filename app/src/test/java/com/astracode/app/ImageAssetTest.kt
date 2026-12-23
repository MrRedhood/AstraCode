package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

class ImageAssetTest {
    private fun png():ByteArray {
        val bytes=ByteArrayOutputStream();val out=DataOutputStream(bytes)
        out.write(byteArrayOf(137.toByte(),80,78,71,13,10,26,10))
        fun chunk(type:String,data:ByteArray) {
            val name=type.toByteArray();out.writeInt(data.size);out.write(name);out.write(data)
            out.writeInt(CRC32().apply{update(name);update(data)}.value.toInt())
        }
        val header=ByteArrayOutputStream()
        DataOutputStream(header).apply{writeInt(1);writeInt(1);write(byteArrayOf(8,6,0,0,0))}
        chunk("IHDR",header.toByteArray())
        val compressed=ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use{it.write(byteArrayOf(0,0,0,0,0))}
        chunk("IDAT",compressed.toByteArray());chunk("IEND",byteArrayOf())
        return bytes.toByteArray()
    }
    @Test fun generatesOnlyOneExactApprovedPngAndParsesReportedUsage()=runBlocking {
        val request=ImageAssetRequest(imageAssetModels.first(),"Cute little cloud icon",imageAssetSizes.first(),"low",true)
        val bytes=png()
        var calls=0
        val result=generateImageAsset(request,"fixture-token",ImageAssetTransport { token,payload->
            calls++;assertEquals("fixture-token",token)
            val body=JSONObject(payload)
            assertEquals(request.prompt,body.getString("prompt"))
            assertEquals(request.model,body.getString("model"))
            assertEquals(1,body.getInt("n"))
            assertEquals("png",body.getString("output_format"))
            assertEquals("transparent",body.getString("background"))
            assertFalse(body.getBoolean("stream"))
            """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(bytes)}"}],"usage":{"total_tokens":12,"output_tokens":9}}"""
        })
        assertEquals(1,calls);assertArrayEquals(bytes,result.png);assertEquals(12L,result.totalTokens);assertEquals(9L,result.outputTokens)
        assertTrue(runCatching{request.copy(model="unapproved").payload()}.isFailure)
    }
    @Test fun rejectsExternalLinksMalformedMultipleAndDuplicateResultsWithoutChangingDefaultJsonBound() {
        assertTrue(runCatching{parseImageAsset("""{"data":[{"url":"https://example.org/file.png"}]}""")}.isFailure)
        assertTrue(runCatching{parseImageAsset("""{"data":[{"b64_json":"AAAA"},{"b64_json":"AAAA"}]}""")}.isFailure)
        assertTrue(runCatching{parseImageAsset("""{"data":[{"b64_json":"AAAA","b64_json":"BBBB"}]}""")}.isFailure)
        assertTrue(runCatching{ContractJson("\""+"a".repeat(524288)+"\"")}.isFailure)
    }
}
