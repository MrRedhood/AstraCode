package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineDroidSourceTest{
    private val res="""<resources><!-- retained --><string name="welcome">Hello</string><color name="accent">#ABCD</color><style name="Theme.Test"><item name="android:textColor">#ffffff</item></style></resources>"""
    private val manifest="""<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application><activity android:name=".Main" android:exported="false"><intent-filter><action android:name="a.b.C"/></intent-filter></activity></application></manifest>"""
    @Test fun resourceEditsEscapeXmlAndKeepExistingStructure(){
        val edited=droidEditResource(res,"string","welcome","Hi & <there>")
        assertTrue(edited.contains("<!-- retained -->"))
        val next=droidEditResource(edited,"style-item","Theme.Test/android:textColor","#123456")
        assertEquals("Hi & <there>",droidResourceFields(next).single{it.name=="welcome"}.value)
        assertEquals("#123456",droidResourceFields(next).single{it.kind=="style-item"}.value)
        assertThrows(IllegalArgumentException::class.java){droidEditResource(res,"color","accent","hello")}
        assertThrows(IllegalArgumentException::class.java){droidEditResource("<!DOCTYPE resources><resources/>","string","hello","x")}
        assertThrows(IllegalArgumentException::class.java){droidEditResource("<resources><string name=\"a\"><b>x</b></string></resources>","string","a","x")}
    }
    @Test fun manifestDefaultNotExportedAndExactEdits(){
        val with=droidEditManifest(manifest,"service",".Worker","add","")
        assertTrue(droidManifestFields(with).single{it.name==".Worker"}.value.contains("exported=false"))
        assertTrue(with.contains("intent-filter"))
        val edited=droidEditManifest(with,"activity",".Main","enabled","false")
        assertTrue(droidManifestFields(edited).single{it.name==".Main"}.value.contains("enabled=false"))
        val permission=droidEditManifest(edited,"permission","android.permission.INTERNET","add","")
        assertTrue(droidManifestFields(permission).any{it.kind=="permission"})
        assertFalse(droidManifestFields(droidEditManifest(permission,"permission","android.permission.INTERNET","remove","")).any{it.kind=="permission"})
        assertThrows(IllegalArgumentException::class.java){droidEditManifest(manifest,"provider",".Data","add","")}
    }
    @Test fun smaliSimpleStructure(){
        val valid=".class public Lexample/Main;\n.super Ljava/lang/Object;\n.method public foo()V\n .locals 0\n return-void\n.end method"
        assertTrue(droidCheckSmali(valid).isEmpty())
        assertTrue(droidCheckSmali(valid.substringBefore(".end method")).any{it.contains("Unclosed")})
    }
    @Test fun reviewRejectsTruncatedChangedRegion(){
        assertFalse(droidExactReviewFits(Revision("Main.smali","a".repeat(7000),"b".repeat(7000))))
        assertTrue(droidExactReviewFits(Revision("Main.smali","keep\none\nend","keep\ntwo\nend")))
    }
}
