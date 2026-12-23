package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import dev.astra.starter.NotesActivity
import dev.astra.starter.TasksActivity
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class AndroidProductTemplateUiTest {
    @Test fun twoOfflineStarterProductsHaveCompiledActivitiesAndDistinctProjects() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val outputs = mutableListOf<String>()
        for ((variant,activity) in listOf(
            ProjectStarter.OFFLINE_NOTES to NotesActivity::class.java,
            ProjectStarter.OFFLINE_TASKS to TasksActivity::class.java,
        )) {
            val root = Files.createTempDirectory(context.cacheDir.toPath(),"factory-kotlin").toFile()
            try {
                FileManagementSystem(root.toPath()).use { files ->
                    variant.populate(files,context.assets)
                    val name = activity.simpleName
                    val manifest = files.readText("app/src/main/AndroidManifest.xml").text
                    val kotlin = files.readText("app/src/main/java/dev/astra/starter/$name.kt").text
                    assertTrue(manifest.contains("android:name=\".$name\""))
                    assertFalse(manifest.contains("android.permission.INTERNET"))
                    assertEquals(context.assets.open("starter-products/$name.kt").bufferedReader().use { it.readText() },kotlin)
                    assertTrue(files.readBytes("gradle/wrapper/gradle-wrapper.jar").size > 1024)
                    val appId = requireNotNull(Regex("applicationId = \"([^\"]+)\"")
                        .find(files.readText("app/build.gradle.kts").text)).groupValues[1]
                    outputs += appId
                    assertTrue(runCatching { variant.populate(files,context.assets) }.isFailure)
                }
            } finally { root.deleteRecursively() }
        }
        assertEquals(2,outputs.distinct().size)
    }
    @Test fun factoryCreatesIndependentTwoProductBatchWithoutOverwriting() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"app-factory-batch").toFile()
        try {
            FileManagementSystem(root.toPath()).use { files ->
                ProjectStarter.APP_FACTORY.populate(files,context.assets)
                val variants=mapOf("notes" to "NotesActivity","tasks" to "TasksActivity")
                val ids=variants.map{(product,activity)->
                    val prefix="products/$product/"
                    assertTrue(files.readText(prefix+"app/src/main/AndroidManifest.xml").text.contains(".$activity"))
                    assertEquals(context.assets.open("starter-products/$activity.kt").bufferedReader().use{it.readText()},
                        files.readText(prefix+"app/src/main/java/dev/astra/starter/$activity.kt").text)
                    assertTrue(files.readBytes(prefix+"gradle/wrapper/gradle-wrapper.jar").size>1024)
                    requireNotNull(Regex("applicationId = \"([^\"]+)\"").find(files.readText(prefix+"app/build.gradle.kts").text)).groupValues[1]
                }
                assertEquals(2,ids.distinct().size)
                assertEquals(factoryBuildScript,files.readText("build-products.sh").text)
                assertTrue(runCatching{ProjectStarter.APP_FACTORY.populate(files,context.assets)}.isFailure)
            }
        }finally{root.deleteRecursively()}
    }
}
