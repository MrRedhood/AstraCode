package com.astracode.app
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test
class RobotSwipeGazeTest{
    @Test fun directionalGesturesAndInvalidInputs(){
        assertEquals(MascotPose.Wave,robotSwipePose(50f,0f,12f,150))
        assertEquals(MascotPose.Curious,robotSwipePose(-50f,0f,12f,150))
        assertEquals(MascotPose.Stretch,robotSwipePose(0f,-50f,12f,150))
        assertEquals(MascotPose.Sleepy,robotSwipePose(0f,50f,12f,150))
        assertNull(robotSwipePose(50f,50f,12f,150))
        assertNull(robotSwipePose(0f,0f,12f,150))
        assertNull(robotSwipePose(60f,0f,12f,500))
        assertNull(robotSwipePose(Float.NaN,0f,12f,150))
        assertEquals("left",robotGazeDirection(robotGazeVector(Offset(100f,50f),Offset(0f,30f))))
        assertEquals("up",robotGazeDirection(robotGazeVector(Offset(0f,100f),Offset(5f,0f))))
        assertEquals("center",robotGazeDirection(robotGazeVector(null,Offset.Zero)))
    }
}
