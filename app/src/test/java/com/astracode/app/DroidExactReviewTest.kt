package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
class DroidExactReviewTest{
    @Test fun noSilentlyClippedSourceReview(){
        val small=Revision("AndroidManifest.xml","old","new")
        assertEquals(small.diff(),exactDroidReviewDiff(small))
        assertThrows(IllegalArgumentException::class.java){exactDroidReviewDiff(Revision("AndroidManifest.xml","x".repeat(8000),"y".repeat(8000)))}
    }
}
