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
                assertNull(frameworkStarterGuard(storage, DevProfile.REACT))
                assertNull(frameworkStarterGuard(storage, DevProfile.NATIVE))
                storage.writeText("README.md", setup.planningReadme() + "\nManual note")
                assertNull(frameworkStarterGuard(storage, DevProfile.FLUTTER))
                storage.writeText("README.md", setup.planningReadme())
                storage.writeText("important.txt", "retain")
                assertNull(frameworkStarterGuard(storage, DevProfile.FLUTTER))
                assertEquals("retain", storage.readText("important.txt").text)
            }
        } finally { root.deleteRecursively() }
    }
}
