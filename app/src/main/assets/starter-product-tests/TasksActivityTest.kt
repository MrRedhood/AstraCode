package dev.astra.starter
import org.junit.Assert.*
import org.junit.Test
class TasksActivityTest{
    @Test fun tracksOpenTasks(){assertEquals(2,openTaskCount(listOf(false,true,false)));assertEquals(0,openTaskCount(listOf(true,true)))}
}
