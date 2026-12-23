package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class DeviceVisualRegressionTest {
    private val black=DeviceVisualSample("emulator-5554","com.example.demo",1080,1920,"a".repeat(64),1L,List(96*128*3){0})
    @Test fun sameSamplePassesAndRestoresExactly(){
        val restored=DeviceVisualSample.restore(black.encode())
        assertEquals(black,restored)
        val result=compareDeviceVisual(black,requireNotNull(restored),0,0)
        assertTrue(result.passed)
        assertEquals(0,result.changedBasisPoints)
        assertEquals(0,result.meanChannelBasisPoints)
    }
    @Test fun genuinePixelChangesAndToleranceAreMeasured(){
        val red=black.copy(sha="b".repeat(64),grid=List(96*128*3){if(it%3==0)255 else 0})
        val result=compareDeviceVisual(black,red,12,200)
        assertFalse(result.passed)
        assertEquals(10000,result.changedBasisPoints)
        assertEquals(3333,result.meanChannelBasisPoints)
        val one=black.copy(grid=black.grid.toMutableList().apply{this[0]=40})
        assertFalse(compareDeviceVisual(black,one,0,0).passed)
        assertTrue(compareDeviceVisual(black,one,40,0).passed)
        assertTrue(compareDeviceVisual(black,one,0,1).passed)
    }
    @Test fun targetAndSizeMismatchRejectInsteadOfPassing(){
        assertTrue(runCatching{compareDeviceVisual(black,black.copy(width=720),20,10000)}.isFailure)
        assertTrue(runCatching{compareDeviceVisual(black,black.copy(serial="other"),20,10000)}.isFailure)
        assertTrue(runCatching{compareDeviceVisual(black,black.copy(pkg="com.other.app"),20,10000)}.isFailure)
        assertTrue(runCatching{DeviceVisualSample.restore(black.encode()+("rgb" to "bad"))}.isFailure)
    }
    @Test fun captureUsesSelectedDeviceAndForegroundBeforeAndAfter(){
        val script=deviceVisualCommand("emulator-5554","com.example.demo","build/astracode/visual-123.png")
        val guard=focusGuard("adb -s emulator-5554","com.example.demo")
        assertTrue(script.startsWith(guard+" && "))
        assertTrue(script.contains("adb -s emulator-5554 exec-out screencap -p"))
        assertTrue(script.endsWith(" && "+guard))
        assertTrue(runCatching{deviceVisualCommand("bad;command","com.example.demo","build/astracode/visual-123.png")}.isFailure)
        assertTrue(runCatching{deviceVisualCommand("emulator-5554","com.example.demo","../secret.png")}.isFailure)
    }
}
