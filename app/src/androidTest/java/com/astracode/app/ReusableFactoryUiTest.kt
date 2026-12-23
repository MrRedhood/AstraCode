package com.astracode.app
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.astracode.filesystem.FileManagementSystem
import dev.astra.starter.calculateDecimal
import dev.astra.starter.nextInventoryCount
import dev.astra.starter.checkedNote
import dev.astra.starter.openTaskCount
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ReusableFactoryUiTest{
    @Test fun generatedArbitraryReusableInstancesHaveUniqueIdsAndRunnableTests(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"reusable-products").toFile()
        val plan=FactoryPlan(listOf(FactoryProduct("one","Budget calculator",ProjectStarter.OFFLINE_CALCULATOR),
            FactoryProduct("two","Store stock",ProjectStarter.OFFLINE_INVENTORY),FactoryProduct("three","Research notes",ProjectStarter.OFFLINE_NOTES)))
        try{
            FileManagementSystem(root.toPath()).use{files->
                populateFactoryPlan(files,context.assets,plan)
                val ids=plan.products.map{product->
                    val path="products/"+product.slug+"/"
                    val script=files.readText(path+"app/build.gradle.kts").text
                    assertTrue(script.contains("junit:junit:4.13.2"))
                    assertTrue(files.readText(path+"app/src/main/AndroidManifest.xml").text.contains(product.title))
                    assertTrue(files.readText(path+"app/src/test/java/dev/astra/starter/"+product.template.activityTemplate+"Test.kt").text.contains("@Test"))
                    requireNotNull(Regex("applicationId = \"([^\"]+)\"").find(script)).groupValues[1]
                }
                assertEquals(3,ids.distinct().size)
                assertTrue(files.readText("build-products.sh").text.contains("'one' 'two' 'three'"))
                assertEquals(plan,FactoryPlan.decode(files.readText("factory-plan.json").text))
                assertTrue(runCatching{populateFactoryPlan(files,context.assets,plan)}.isFailure)
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun realShippedProductLogicHandlesBoundsAndDecimalArithmetic(){
        assertEquals("0.3",calculateDecimal("0.1","0.2","+"))
        assertTrue(runCatching{calculateDecimal("1","0","÷")}.isFailure)
        assertEquals(0,nextInventoryCount(0,-1));assertEquals(1000000,nextInventoryCount(1000000,1))
        assertEquals(" note ",checkedNote(" note "));assertEquals(1,openTaskCount(listOf(true,false)))
        assertTrue(runCatching{FactoryProduct("../bad","Bad",ProjectStarter.OFFLINE_NOTES)}.isFailure)
    }
}
