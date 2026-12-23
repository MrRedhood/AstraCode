package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class VirtualDesktopTest {
    @Test fun generatedDesktopBindsBothListenersToLoopbackAndRequiresPassword() {
        assertTrue(desktopStartScript.contains("tigervncserver :9 -localhost yes -SecurityTypes VncAuth"))
        assertTrue(desktopStartScript.contains("websockify --web /usr/share/novnc --file-only 127.0.0.1:6089 127.0.0.1:5909"))
        assertTrue(desktopStartScript.contains("Display :9 already exists"))
        assertTrue(desktopStartScript.contains("tigervncpasswd"))
        assertTrue(desktopStartScript.contains("if [ \"$"+"started\" = 1 ]; then tigervncserver -kill :9"))
        assertFalse(desktopStartScript.contains("0.0.0.0"))
        assertFalse(desktopStartScript.contains("SecurityTypes None"))
        assertTrue(DESKTOP_LOCAL_URL.startsWith("http://127.0.0.1:6089/"))
    }
    @Test fun remotePageRequiresExactHttpsWithoutCredentialsOrHiddenQuery() {
        assertEquals("https://example.org/vnc.html",trustedDesktopUrl("https://example.org/vnc.html"))
        assertTrue(runCatching{trustedDesktopUrl("http://example.org/vnc.html")}.isFailure)
        assertTrue(runCatching{trustedDesktopUrl("https://user:pass@example.org/vnc.html")}.isFailure)
        assertTrue(runCatching{trustedDesktopUrl("https://example.org/vnc.html?token=secret")}.isFailure)
    }
}
