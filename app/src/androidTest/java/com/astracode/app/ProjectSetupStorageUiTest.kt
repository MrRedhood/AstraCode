package com.astracode.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.AstraCodeTheme
import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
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


class ProjectWindowLayoutUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun compactProjectFormKeepsValidationTemplatesDropdownsAndExactCreationReachable(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        var name by mutableStateOf("")
        var setup by mutableStateOf(ProjectSetup())
        var large by mutableStateOf(false)
        var shown by mutableStateOf(true)
        var imports=0
        var creates=0
        var submitted:ProjectSetup?=null
        var submittedName=""
        var readmeFlag=false
        var ignoreFlag=false
        var cloneFlag=false
        var chatFlag=false
        var targetPixels=0
        var edgeTolerancePixels=0
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"project-form-layout").toFile()
        try {
            compose.setContent {
                val actualDensity=LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(actualDensity,if(large)2f else 1f)){
                    AstraCodeTheme {
                        val renderedDensity=LocalDensity.current
                        SideEffect{
                            targetPixels=with(renderedDensity){48.dp.roundToPx()}
                            edgeTolerancePixels=with(renderedDensity){1.dp.roundToPx()}
                        }
                        if(shown)ProjectWindow(name,{name=it},setup,{setup=it},listOf("Reserved"),
                            openFolder={imports++},close={shown=false},
                            create={readme,ignore,clone,chat->
                                creates++;submitted=setup;submittedName=name
                                readmeFlag=readme;ignoreFlag=ignore;cloneFlag=clone!=null;chatFlag=chat
                            })
                    }
                }
            }
            val confirm=compose.onNodeWithTag("workspace-create-confirm").assertIsDisplayed().assertIsNotEnabled()
            compose.onNodeWithTag("project-create-readiness").assertIsDisplayed()
                .assertTextContains("Enter a visible project name.")
            // Location remains only an explicit Import route, not an
            // implicit change to the scope of a newly created private project.
            compose.onNodeWithTag("project-location").performScrollTo().assertIsDisplayed()
                .assertTextContains("AstraCode / Private projects").performClick()
            compose.onNodeWithTag("workspace-create-confirm").assertDoesNotExist()
            compose.onNodeWithText("Choose folder",substring=false).assertIsDisplayed().performClick()
            compose.runOnIdle{assertEquals(1,imports);assertEquals(0,creates)}
            compose.onNodeWithText("Scaffold",substring=false).assertIsDisplayed().performClick()
            val input=compose.onNodeWithTag("workspace-create-name").assertIsDisplayed()
            input.performTextInput("Reserved")
            input.performImeAction()
            compose.waitUntil(5_000){runCatching{
                compose.onNodeWithTag("project-create-readiness").assertIsDisplayed()
                    .assertTextContains("Choose a different name.")
            }.isSuccess}
            confirm.assertIsNotEnabled()
            input.performScrollTo().performClick().performTextReplacement("Layout project")
            input.assertIsFocused()
            input.performImeAction()
            input.assertIsNotFocused().assertTextContains("Layout project")
            // The actual compact dropdown remains reachable after editing.
            val framework=compose.onNodeWithTag("project-framework").performScrollTo().assertIsDisplayed()
            framework.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithTag("framework-option-none").assertIsSelected()
            compose.onNodeWithTag("starter-WEB").performScrollTo().assertIsDisplayed().performClick()
            confirm.assertIsEnabled()

            // Re-measure the actual dialog at enlarged system typography.
            compose.runOnIdle{large=true}
            compose.waitForIdle()
            // SegmentBar scrolls only when its measured labels do not fit.
            // A fully visible tab is a real tappable target; requesting a
            // Scroll SemanticsAction when there is no scroll ancestor fails.
            val templates=compose.onNodeWithText("Templates",substring=false)
            if(runCatching{templates.assertIsDisplayed()}.isFailure)templates.performScrollTo()
            templates.assertIsDisplayed().assertHasClickAction().assertIsEnabled().performTouchInput{click(center)}
            templates.assertIsSelected()
            compose.onNodeWithTag("project-template-WEB").performScrollTo().assertIsDisplayed().performClick()
            // Template return starts at the top instead of inheriting
            // the previous tab's scroll; the project name and real stack survive.
            compose.waitUntil(5_000){runCatching{input.assertIsDisplayed().assertTextContains("Layout project")}.isSuccess}
            compose.runOnIdle{assertEquals(ProjectStarter.WEB,setup.starter)}
            // Use the actual visible pixel bounds and the same Compose
            // density's rounded layout pixels; fractional dp conversions
            // can make a valid 48dp hit target read slightly below 48dp.
            val viewport=compose.onNodeWithTag("project-form-scroll").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val options=compose.onNodeWithTag("project-options").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val footer=confirm.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(targetPixels>0)
            assertTrue("Large-text form retains a usable viewport: ${viewport.height}px / ${targetPixels}px",viewport.height>=targetPixels)
            assertTrue("Options and Create are outside the scrolling viewport",
                options.bottom<=viewport.top+edgeTolerancePixels&&footer.top+edgeTolerancePixels>=viewport.bottom)

            framework.performScrollTo().assertIsDisplayed().assertTextContains("HTML5 / CSS (static website)").performClick()
            compose.onNodeWithTag("starter-WEB").performScrollTo().assertIsDisplayed().assertIsSelected()
            compose.onNodeWithTag("framework-option-other").performScrollTo().assertIsDisplayed().performClick()
            confirm.assertIsNotEnabled()
            val readiness=compose.onNodeWithTag("project-create-readiness")
            compose.waitUntil(5_000){compose.onAllNodesWithTag("project-create-readiness").fetchSemanticsNodes().isNotEmpty()}
            if(compose.onAllNodesWithTag("project-inline-footer").fetchSemanticsNodes().isNotEmpty())readiness.performScrollTo()
            readiness.assertIsDisplayed().assertTextContains("Complete every required custom stack choice.")
            val custom=compose.onNodeWithTag("project-custom-framework").performScrollTo().assertIsDisplayed()
            custom.performTextInput("Custom stack")
            custom.performImeAction()
            custom.assertIsNotFocused().assertTextContains("Custom stack")
            val language=compose.onNodeWithTag("project-language").performScrollTo().assertIsDisplayed()
            val languageBounds=language.fetchSemanticsNode().boundsInRoot
            assertTrue("48dp language target: ${languageBounds.height}px / ${targetPixels}px", languageBounds.height>=targetPixels)
            language.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithTag("project-language-option-python").performScrollTo().assertIsDisplayed().performClick()
            val target=compose.onNodeWithTag("project-target").performScrollTo().assertIsDisplayed()
            val targetBounds=target.fetchSemanticsNode().boundsInRoot
            assertTrue("48dp target dropdown: ${targetBounds.height}px / ${targetPixels}px", targetBounds.height>=targetPixels)
            target.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            compose.onNodeWithTag("project-target-option-embedded").performScrollTo().assertIsDisplayed().performClick()
            compose.onNodeWithTag("project-options").assertIsDisplayed().performClick()
            val ignore=compose.onNodeWithTag("project-create-ignore").performScrollTo().assertIsDisplayed()
            ignore.performClick()
            assertEquals(ToggleableState.On,ignore.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            val chat=compose.onNodeWithTag("create-with-chat")
            if(compose.onAllNodesWithTag("project-inline-footer").fetchSemanticsNodes().isNotEmpty())chat.performScrollTo()
            chat.assertIsDisplayed().assertTextContains("Continue in AstraCode chat").assertHasClickAction().performClick()
            assertEquals(ToggleableState.On,chat.fetchSemanticsNode().config[SemanticsProperties.ToggleableState])
            confirm.assertIsDisplayed().assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(1,creates);assertEquals("Layout project",submittedName)
                assertFalse(readmeFlag);assertTrue(ignoreFlag);assertTrue(chatFlag);assertFalse(cloneFlag)
                assertEquals("Custom stack",submitted?.frameworkLabel)
                assertEquals("Python",submitted?.languageLabel)
                assertEquals("Embedded / IoT",submitted?.targetLabel)
                assertEquals(ProjectStarter.EMPTY,submitted?.starter)
            }
            // Verify the selected value is still the actual persisted planning
            // metadata, and does not create a mismatched runnable starter.
            FileManagementSystem(root.toPath()).use{storage->
                requireNotNull(submitted).populate(storage,context.assets,submittedName)
                val meta=org.json.JSONObject(storage.readText(PROJECT_META_PATH).text)
                assertEquals("Custom stack",meta.getString("framework"))
                assertEquals("Python",meta.getString("language"))
                assertEquals("Embedded / IoT",meta.getString("target"))
                assertFalse(meta.getBoolean("bundledStarter"))
                assertTrue(storage.readText("README.md").text.contains("does not yet contain generated framework code"))
                assertFalse(storage.exists("index.html"))
            }
        } finally {
            compose.runOnIdle{shown=false}
            compose.waitForIdle()
            root.deleteRecursively()
        }
    }
}
