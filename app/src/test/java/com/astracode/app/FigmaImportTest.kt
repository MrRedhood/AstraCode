package com.astracode.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

class FigmaImportTest {
    private val selection=FigmaSelection("ExampleFileKey","1:2")
    private val design="""{"nodes":{"1:2":{"document":{"id":"1:2","type":"FRAME","name":"Home","absoluteBoundingBox":{"width":360,"height":800},"children":[{"id":"1:3","type":"TEXT","name":"Title","characters":"Welcome"},{"id":"1:4","type":"TEXT","name":"Hidden","visible":false,"characters":"Secret"}]}}}}"""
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
    @Test fun scopeExactNodeAndStageVisibleTextOnly() {
        assertEquals(selection,figmaSelection("https://www.figma.com/design/ExampleFileKey/Home?node-id=1-2",""))
        assertTrue(runCatching{figmaSelection("https://figma.com.example.org/design/ExampleFileKey/Home?node-id=1-2","")}.isFailure)
        val result=parseFigmaDesign(selection,design)
        assertEquals(2,result.layers.size);assertEquals(360,result.root.width)
        assertEquals(listOf("Welcome"),result.labels().map{it.label})
        assertTrue(runCatching{parseFigmaDesign(FigmaSelection("ExampleFileKey","1:9"),design)}.isFailure)
        assertTrue(runCatching{parseFigmaDesign(selection,design.replace("\"id\":\"1:2\"","\"id\":\"1:9\""))}.isFailure)
    }
    @Test fun bearerNeverSentToAssetHostAndCorruptPngRejected()=runBlocking {
        var apiCalls=0;var assetCalls=0
        val bytes=png()
        val importer=FigmaImporter(FigmaTransport { url,token,_ ->
            if(url.host=="api.figma.com") {
                apiCalls++;assertEquals("fixture-token",token);assertEquals("1:2",url.queryParameter("ids"))
                if(url.encodedPath.startsWith("/v1/images/")) {
                    assertEquals("png",url.queryParameter("format"))
                    """{"err":null,"images":{"1:2":"https://example.org/asset.png?expires=1"}}""".toByteArray()
                } else design.toByteArray()
            } else {
                assetCalls++;assertEquals("example.org",url.host);assertNull(token);bytes
            }
        })
        assertEquals("Welcome",importer.design(selection,"fixture-token").labels().single().label)
        val address=importer.renderedAddress(selection,"fixture-token")
        assertEquals(2,apiCalls);assertEquals(0,assetCalls)
        assertArrayEquals(bytes,importer.image(address));assertEquals(1,assetCalls)
        assertTrue(runCatching{requireFigmaPng(bytes.copyOf().apply{this[20]=(this[20].toInt() xor 1).toByte()})}.isFailure)
        assertTrue(runCatching{figmaAssetAddress("http://example.org/asset.png")}.isFailure)
        assertTrue(runCatching{figmaAssetAddress("https://127.0.0.1/asset.png")}.isFailure)
        assertTrue(runCatching{figmaAssetAddress("https://user:password@example.org/asset.png")}.isFailure)
    }
}
