package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class AccessibilityAuditTest {
    @Test fun inspectsSelectedNonPasswordNodesAndNeverReportsScreenText() {
        val xml = """<hierarchy>
          <node package="com.example.test" class="android.widget.Button" clickable="true" bounds="[0,0][30,30]" />
          <node package="com.example.test" class="android.widget.Button" clickable="true" bounds="[0,0][100,100]"><node package="com.example.test" text="private text" /></node>
          <node package="com.example.test" clickable="true" password="true" text="private password" />
          <node package="other.app" clickable="true" text="foreign data" />
        </hierarchy>"""
        val result = auditDeviceHierarchy(xml,"com.example.test",160,1.3f)
        assertEquals(3,result.inspected)
        assertEquals(2,result.focused)
        assertEquals(1,result.findings.size)
        assertTrue(result.findings.single().missingLabel)
        assertTrue(result.findings.single().shortTarget)
        assertFalse(result.report().contains("private"))
        assertFalse(result.report().contains("foreign"))
        assertTrue(result.report().contains("1.3"))
        assertFalse(auditDeviceHierarchy(xml,"com.example.test",null,null).findings.single().shortTarget)
    }
    @Test fun rejectsTruncatedUnsafeOrWrongPackageHierarchies() {
        assertTrue(runCatching { auditDeviceHierarchy("<hierarchy>","com.example.test",160,1f) }.isFailure)
        assertTrue(runCatching { auditDeviceHierarchy("<!DOCTYPE hierarchy><hierarchy></hierarchy>","com.example.test",160,1f) }.isFailure)
        assertTrue(runCatching { auditDeviceHierarchy("""<hierarchy><node package="other.app"/></hierarchy>""","com.example.test",160,1f) }.isFailure)
    }
}
