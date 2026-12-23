package dev.astra.starter
import org.junit.Assert.*
import org.junit.Test
class CalculatorActivityTest{
    @Test fun exactDecimalOperationsAndZeroGuard(){
        assertEquals("0.3",calculateDecimal("0.1","0.2","+"))
        assertEquals("6",calculateDecimal("3","2","×"))
        assertEquals("0.5",calculateDecimal("1","2","÷"))
        assertTrue(runCatching{calculateDecimal("1","0","÷")}.isFailure)
    }
}
