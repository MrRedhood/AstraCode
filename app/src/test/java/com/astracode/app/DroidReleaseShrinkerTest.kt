package com.astracode.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DroidReleaseShrinkerTest{
    private val fixture=JSONObject(requireNotNull(javaClass.getResourceAsStream("/droid-shrink-fixture.json")).bufferedReader().use{it.readText()})
    private val before=fixture.getString("before")
    @Test fun exactFlagsOnlyAndIdempotent(){
        val after=fixture.getString("after")
        assertEquals(after,droidShrinkRelease(before))
        assertEquals(after,droidShrinkRelease(after))
        assertEquals("Selected artifact bytes: 100 → 80 (20 fewer).",droidArtifactSizeComparison(100,80))
        assertEquals("Selected artifact bytes: 80 → 100 (20 more).",droidArtifactSizeComparison(80,100))
    }
    @Test fun unsafeOrUnsupportedReleaseConfigurationsAreRejected(){
        listOf(
            before.replace("com.android.application","com.android.library"),
            before.replace("isMinifyEnabled = false","isMinifyEnabled = provider.get()"),
            before.replace("isShrinkResources = false","isShrinkResources = false\n            isShrinkResources = true"),
            before.replace("isShrinkResources = false","// isShrinkResources = false"),
            before.replace("proguard-android-optimize.txt","custom.txt"),
            before.replace("release {","debug {"),
            before.replace("release {","release {\n            setProperty(\"isMinifyEnabled\", true)"),
            before.replace("release {","/* release { */"),
            before+"android.buildTypes.getByName(\"release\").isMinifyEnabled = false\n",
            before.replace("release {","release { }")
        ).forEach{assertTrue(runCatching{droidShrinkRelease(it)}.isFailure)}
        assertEquals(fixture.getString("after").replace("isMinifyEnabled = true","isMinifyEnabled = true // preserve"),droidShrinkRelease(before.replace("isMinifyEnabled = false","isMinifyEnabled = false // preserve")))
    }
}
