package com.astracode.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeMinimapTest {
    @Test fun everyLineIsReachableAcrossFullMapHeight() {
        assertEquals(1,minimapLineAt(0f,200f,20))
        assertEquals(11,minimapLineAt(100f,200f,20))
        assertEquals(20,minimapLineAt(199f,200f,20))
        assertEquals(20,minimapLineAt(200f,200f,20))
        assertEquals(1,minimapLineAt(-100f,200f,20))
        assertEquals(20,minimapLineAt(500f,200f,20))
    }

    @Test fun invalidGeometryOrSingleLineSafelyStartsAtFirstLine() {
        assertEquals(1,minimapLineAt(10f,0f,20))
        assertEquals(1,minimapLineAt(Float.NaN,100f,20))
        assertEquals(1,minimapLineAt(100f,100f,1))
    }
}
