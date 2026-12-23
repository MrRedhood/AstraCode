package com.astracode.app

import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

class MotionTimelineTest {
    private val draft=MotionDraft("rise",1200,listOf(MotionFrame(0,0,50,-180),
        MotionFrame(25,80,120,90),MotionFrame(100,100,100,0)))
    @Test fun interpolationObeysActualKeyframeSpacingAndLimits() {
        assertEquals(MotionSample(0f,.5f,-180f),draft.sample(-5f))
        val midpoint=draft.sample(12.5f)
        assertEquals(.4f,midpoint.opacity,.001f)
        assertEquals(.85f,midpoint.scale,.001f)
        assertEquals(-45f,midpoint.rotation,.001f)
        val late=draft.sample(62.5f)
        assertEquals(.9f,late.opacity,.001f)
        assertEquals(1.1f,late.scale,.001f)
        assertEquals(45f,late.rotation,.001f)
        assertEquals(MotionSample(1f,1f,0f),draft.sample(110f))
    }
    @Test fun rejectsInvalidDraftAndRoundTripsExactFrames() {
        assertEquals(draft,MotionDraft.restore(draft.save()))
        assertNull(MotionDraft.restore(emptyMap()))
        assertTrue(runCatching { draft.copy(name="../unsafe") }.isFailure)
        assertTrue(runCatching { draft.copy(frames=draft.frames.reversed()) }.isFailure)
        assertTrue(runCatching { draft.copy(frames=draft.frames+draft.frames.last()) }.isFailure)
        assertTrue(runCatching { MotionDraft.restore(draft.save()+("frames" to "0,0,50,-180;100,100,100,200")) }.isFailure)
    }
    @Test fun exportsValidStructuredAndroidAnimationAndCssKeyframes() {
        val factory=DocumentBuilderFactory.newInstance().apply { isNamespaceAware=true }
        val xml=factory.newDocumentBuilder().parse(ByteArrayInputStream(draft.androidAnimator().toByteArray()))
        val root=xml.documentElement
        val ns="http://schemas.android.com/apk/res/android"
        assertEquals("objectAnimator",root.tagName)
        assertEquals("1200",root.getAttributeNS(ns,"duration"))
        val tracks=root.getElementsByTagName("propertyValuesHolder")
        assertEquals(4,tracks.length)
        val first=tracks.item(0) as org.w3c.dom.Element
        assertEquals("alpha",first.getAttributeNS(ns,"propertyName"))
        val second=first.getElementsByTagName("keyframe").item(1) as org.w3c.dom.Element
        assertEquals("0.25",second.getAttributeNS(ns,"fraction"))
        assertEquals("0.80",second.getAttributeNS(ns,"value"))
        assertTrue(draft.cssAnimation().contains("25% { opacity: 0.80; transform: rotate(90deg) scale(1.20); }"))
        assertTrue(draft.cssAnimation().contains("animation: rise 1200ms linear both"))
        assertTrue(draft.cssAnimation().contains("prefers-reduced-motion"))
    }
}
