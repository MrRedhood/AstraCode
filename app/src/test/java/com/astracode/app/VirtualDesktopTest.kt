package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class VirtualDesktopTest {
    @Test fun generatedDesktopBindsBothListenersToLoopbackAndRequiresPassword() {
        assertTrue(desktopStartScript.contains("Xtigervnc :9 -localhost yes -rfbport 5909 -SecurityTypes VncAuth"))
        assertTrue(desktopStartScript.contains("websockify --web /usr/share/novnc --file-only 127.0.0.1:6089 127.0.0.1:5909"))
        assertTrue(desktopStartScript.contains("Display :9 is in use"))
        assertTrue(desktopStartScript.contains("tigervncpasswd"))
        assertTrue(desktopStartScript.contains("-nolisten tcp -auth"))
        assertTrue(desktopStartScript.contains("flock -n 8"))
        assertTrue(desktopStopScript.contains("kill -TERM \"$"+"owner\""))
        assertFalse(desktopStartScript.contains("tigervncserver -kill"))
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
    @Test fun statusAndStopRequireExactLiveProcessIdentity(){
        assumeTrue(File("/proc/self/stat").isFile)
        val home=Files.createTempDirectory("astra-desktop-test").toFile()
        val state=File(home,".config/astracode-desktop/owner")
        val common=desktopStatusScript.substringBefore("if owned;")
        val ownerFixture=common+"""
            # ASTRACODE_DESKTOP_SESSION_V2
            mkdir -p "${'$'}config"
            sleep 40 & vnc=${'$'}!
            sleep 40 & proxy=${'$'}!
            sleep 40 & desktop=${'$'}!
            trap 'kill "${'$'}vnc" "${'$'}proxy" "${'$'}desktop" 2>/dev/null || true; rm -f "${'$'}state"; exit 0' TERM EXIT
            owner=${'$'}BASHPID
            printf '%s %s %s %s %s %s %s %s\n' "${'$'}owner" "${'$'}(stamp "${'$'}owner")" "${'$'}vnc" "${'$'}(stamp "${'$'}vnc")" "${'$'}proxy" "${'$'}(stamp "${'$'}proxy")" "${'$'}desktop" "${'$'}(stamp "${'$'}desktop")" > "${'$'}state"
            wait
        """.trimIndent()
        fun launch(script:String)=ProcessBuilder("bash","-c",script).redirectErrorStream(true).apply{environment()["HOME"]=home.absolutePath}.start()
        fun control(script:String):Pair<Int,String>{
            val process=launch(script)
            try{assertTrue(process.waitFor(15,TimeUnit.SECONDS));return process.exitValue() to process.inputStream.bufferedReader().readText()}
            finally{process.destroyForcibly()}
        }
        val owner=launch(ownerFixture)
        try{
            repeat(50){if(!state.isFile || state.length()==0L)Thread.sleep(100)}
            val original=state.readText()
            assertTrue(control(desktopStatusScript).second.contains("ASTRA_DESKTOP_OWNED"))
            val fields=original.trim().split(' ').toMutableList();fields[1]="0"
            state.writeText(fields.joinToString(" ")+"\n")
            assertTrue(control(desktopStatusScript).second.contains("ASTRA_DESKTOP_UNVERIFIED"))
            assertNotEquals(0,control(desktopStopScript).first)
            assertTrue(owner.isAlive)
            state.writeText(original)
            val stopped=control(desktopStopScript)
            assertEquals(0,stopped.first);assertTrue(stopped.second.contains("ASTRA_DESKTOP_STOPPED"))
            assertTrue(owner.waitFor(5,TimeUnit.SECONDS));assertFalse(state.exists())
        }finally{owner.destroy();if(!owner.waitFor(2,TimeUnit.SECONDS))owner.destroyForcibly();home.deleteRecursively()}
    }
}
