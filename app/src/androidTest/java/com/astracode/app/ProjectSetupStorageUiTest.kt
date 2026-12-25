package com.astracode.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ProjectSetupStorageUiTest {
    @Test fun selectedFlaskCreatesRealBundledSourcesAndPreservesMetadata() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "flask-setup").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val setup = ProjectSetup().chooseFramework("flask")
                setup.populate(storage, context.assets)
                assertEquals(ProjectStarter.PYTHON, setup.starter)
                assertTrue(storage.readText("server.py").text.contains("Flask"))
                assertTrue(storage.readText("requirements.txt").text.contains("Flask"))
                assertTrue(storage.readText("test_server.py").text.isNotEmpty())
                assertTrue(storage.readText(PROJECT_META_PATH).text.contains("Embedded").not())
                assertTrue(storage.readText(PROJECT_META_PATH).text.contains("PYTHON"))
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun frameworkInitializationAcceptsOnlyUnchangedMatchingPlan() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "framework-setup").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val setup = ProjectSetup().chooseFramework("flutter").copy(target = "android-tablet")
                setup.populate(storage, context.assets)
                storage.writeText(".gitignore", PROJECT_DEFAULT_IGNORE)
                assertNotNull(frameworkStarterGuard(storage, DevProfile.FLUTTER))
                val detected = requireNotNull(selectedFrameworkPlan(storage))
                assertEquals(DevProfile.FLUTTER, detected.profile)
                assertEquals("android-tablet", detected.setup.target)
                assertNotNull(detected.guard)
                assertNull(frameworkStarterGuard(storage, DevProfile.REACT))
                assertNull(frameworkStarterGuard(storage, DevProfile.NATIVE))
                storage.writeText("README.md", setup.planningReadme() + "\nManual note")
                assertNull(frameworkStarterGuard(storage, DevProfile.FLUTTER))
                assertNull(requireNotNull(selectedFrameworkPlan(storage)).guard)
                storage.writeText("README.md", setup.planningReadme())
                storage.writeText("important.txt", "retain")
                assertNull(frameworkStarterGuard(storage, DevProfile.FLUTTER))
                assertEquals("retain", storage.readText("important.txt").text)
                assertNull(requireNotNull(selectedFrameworkPlan(storage)).guard)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun unsupportedFlutterTargetRemainsPlanningOnlyWithoutAutomaticInitializer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "unsupported-framework-plan").toFile()
        try {
            FileManagementSystem(root.toPath()).use { storage ->
                val setup = ProjectSetup().chooseFramework("flutter").copy(target = "ios")
                setup.populate(storage, context.assets)
                assertEquals(ProjectStarter.EMPTY, setup.starter)
                assertNull(selectedFrameworkPlan(storage))
            }
        } finally { root.deleteRecursively() }
    }


    @Test fun realNamedBundledScaffoldsPreserveDisplayAndBuildMetadata() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val name="@Astra & <Lab> \"Q\" 100%"
        val slug=projectMachineSlug(name)
        val parent=Files.createTempDirectory(context.cacheDir.toPath(),"named-bundled-projects").toFile()
        try{
            fun checkStack(framework:String,check:(FileManagementSystem)->Unit){
                val root=parent.resolve(framework).apply{mkdir()}
                FileManagementSystem(root.toPath()).use{storage->
                    ProjectSetup().chooseFramework(framework).populate(storage,context.assets,name)
                    val meta=org.json.JSONObject(storage.readText(PROJECT_META_PATH).text)
                    assertEquals(name,meta.getString("initialProjectName"))
                    assertTrue(meta.getBoolean("bundledStarter"))
                    check(storage)
                }
            }
            checkStack("android"){storage->
                val manifest=storage.readText("app/src/main/AndroidManifest.xml").text
                assertTrue(manifest.contains("android:label=\"@string/$PROJECT_LABEL_RESOURCE_NAME\""))
                assertEquals(androidProjectLabelXml(name),storage.readText(PROJECT_LABEL_RESOURCE_PATH).text)
                assertTrue(storage.readText("settings.gradle.kts").text.contains("rootProject.name = \"$slug\""))
                assertTrue(storage.readText("app/build.gradle.kts").text.contains("applicationId = \"dev.astra.starter.p"))
                assertTrue(storage.exists("app/src/main/java/dev/astra/starter/MainActivity.kt"))
            }
            checkStack("web"){storage->
                val index=storage.readText("index.html").text
                assertTrue(index.contains("<title>"+escapeProjectMarkup(name)+"</title>"))
                assertTrue(index.contains("<p>01 / "+escapeProjectMarkup(name)+"</p>"))
                assertTrue(index.contains("Hello from AstraCode"))
                assertFalse(index.contains("<Lab>"))
            }
            checkStack("node"){storage->
                val manifest=org.json.JSONObject(storage.readText("package.json").text)
                val lock=org.json.JSONObject(storage.readText("package-lock.json").text)
                assertEquals(slug,manifest.getString("name"))
                assertEquals(slug,lock.getString("name"))
                assertEquals(slug,lock.getJSONObject("packages").getJSONObject("").getString("name"))
                assertEquals("node build.js",manifest.getJSONObject("scripts").getString("build"))
                assertTrue(storage.exists("starter.test.js"))
            }
            checkStack("cpp"){storage->
                val cmake=storage.readText("CMakeLists.txt").text
                assertTrue(cmake.contains("project(astra_"+slug.replace('-','_')+" LANGUAGES CXX)"))
                assertTrue(cmake.contains("add_executable(hello main.cpp)"))
                assertTrue(cmake.contains("add_test(NAME hello_smoke COMMAND hello)"))
            }

            // Named planning-only and empty projects must keep the exact
            // existing metadata/guard contract and not invent starter files.
            val planning=parent.resolve("planning").apply{mkdir()}
            FileManagementSystem(planning.toPath()).use{storage->
                val setup=ProjectSetup().chooseFramework("flutter")
                setup.populate(storage,context.assets,name)
                assertEquals(setup.metaText(),storage.readText(PROJECT_META_PATH).text)
                assertNotNull(frameworkStarterGuard(storage,DevProfile.FLUTTER))
                assertFalse(storage.exists("lib/main.dart"))
            }
            FileManagementSystem(parent.resolve("empty").toPath()).use{storage->
                ProjectSetup().populate(storage,context.assets,name)
                assertTrue(storage.listDirectory().isEmpty())
            }
        }finally{parent.deleteRecursively()}
    }

}
