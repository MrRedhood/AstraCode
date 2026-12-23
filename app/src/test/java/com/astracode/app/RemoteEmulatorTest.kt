package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class RemoteEmulatorTest {
    @Test fun renderedCoordinatesMapToActualScreenPixelsAndRejectOutOfBounds() {
        assertEquals(RemotePixel(540,1200),remotePixel(135f,300f,270,600,1080,2400))
        assertEquals(RemotePixel(1079,2399),remotePixel(270f,600f,270,600,1080,2400))
        assertTrue(runCatching{remotePixel(-1f,1f,270,600,1080,2400)}.isFailure)
        assertTrue(runCatching{remotePixel(Float.NaN,1f,270,600,1080,2400)}.isFailure)
    }
    @Test fun exactRemoteInputRequiresEmulatorAndForegroundPackageGuards() {
        val tap=remoteInputCommand("192.168.1.10:5555","com.astra.fixture",1080,2400,RemotePixel(20,40))
        assertTrue(tap.contains("adb -s 192.168.1.10:5555 shell getprop ro.kernel.qemu"))
        assertTrue(tap.contains("com.astra.fixture/"))
        assertTrue(tap.endsWith("adb -s 192.168.1.10:5555 shell input tap 20 40"))
        val swipe=remoteInputCommand("emulator-5554","com.astra.fixture",1080,2400,RemotePixel(540,1800),RemotePixel(540,600))
        assertTrue(swipe.endsWith("shell input swipe 540 1800 540 600 350"))
        assertTrue(runCatching{remoteInputCommand("emulator-5554; rm","com.astra.fixture",1080,2400,RemotePixel(1,1))}.isFailure)
        assertTrue(runCatching{remoteInputCommand("emulator-5554","com.astra.fixture",1080,2400,RemotePixel(1080,0))}.isFailure)
    }
}
