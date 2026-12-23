package dev.astra.starter
import org.junit.Assert.*
import org.junit.Test
class InventoryActivityTest{
    @Test fun quantitiesNeverUnderflowOrExceedBound(){
        assertEquals(0,nextInventoryCount(0,-1));assertEquals(2,nextInventoryCount(1,1));assertEquals(1000000,nextInventoryCount(1000000,1))
    }
}
