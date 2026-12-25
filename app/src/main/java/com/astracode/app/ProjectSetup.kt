package com.astracode.app

import android.content.res.AssetManager
import com.astracode.filesystem.FileManagementSystem
import org.json.JSONObject
import java.security.MessageDigest

/** Selection describes the intended project, not a promise that its build tools exist. */
internal data class ProjectChoice(val id: String, val label: String)
internal data class ProjectFramework(
    val id: String,
    val label: String,
    val language: String,
    val target: String,
    val starter: ProjectStarter = ProjectStarter.EMPTY,
)

internal const val PROJECT_OTHER = "other"
internal const val PROJECT_META_PATH = "astracode-project.json"
internal const val PROJECT_DEFAULT_IGNORE = ".gradle/\nbuild/\nlocal.properties\n.env\nnode_modules/\n"
internal val projectFrameworks = listOf(
    ProjectFramework("none", "None / own layout", "unspecified", "unspecified"),
    ProjectFramework("android", "Android SDK", "kotlin", "android-phone", ProjectStarter.ANDROID),
    ProjectFramework("web", "HTML5 / CSS (static website)", "html", "web", ProjectStarter.WEB),
    ProjectFramework("node", "Node.js", "javascript", "server", ProjectStarter.NODE),
    ProjectFramework("cpp", "CMake", "cpp", "linux", ProjectStarter.CPP),
    ProjectFramework("compose", "Jetpack Compose", "kotlin", "android-phone"),
    ProjectFramework("flutter", "Flutter", "dart", "android-phone"),
    ProjectFramework("react-native", "React Native", "typescript", "android-phone"),
    ProjectFramework("react", "React", "typescript", "web"),
    ProjectFramework("vue", "Vue", "javascript", "web"),
    ProjectFramework("angular", "Angular", "typescript", "web"),
    ProjectFramework("svelte", "Svelte", "typescript", "web"),
    ProjectFramework("next", "Next.js", "typescript", "web"),
    ProjectFramework("express", "Express", "javascript", "server"),
    ProjectFramework("django", "Django", "python", "server"),
    ProjectFramework("flask", "Flask", "python", "server", ProjectStarter.PYTHON),
    ProjectFramework("fastapi", "FastAPI", "python", "server"),
    ProjectFramework("spring", "Spring Boot", "java", "server"),
    ProjectFramework("dotnet", ".NET / ASP.NET Core", "csharp", "server"),
    ProjectFramework("maui", ".NET MAUI", "csharp", "multi"),
    ProjectFramework("electron", "Electron", "typescript", "desktop"),
    ProjectFramework("tauri", "Tauri", "rust", "desktop"),
    ProjectFramework("qt", "Qt", "cpp", "desktop"),
    ProjectFramework("unity", "Unity", "csharp", "multi"),
    ProjectFramework("godot", "Godot", "gdscript", "multi"),
    ProjectFramework("unreal", "Unreal Engine", "cpp", "multi"),
    ProjectFramework("swiftui", "SwiftUI", "swift", "ios"),
    ProjectFramework(PROJECT_OTHER, "Other framework…", "unspecified", "unspecified"),
)
internal val projectLanguages = listOf(
    ProjectChoice("unspecified", "Choose later"),
    ProjectChoice("kotlin", "Kotlin"), ProjectChoice("java", "Java"),
    ProjectChoice("html", "HTML / CSS"), ProjectChoice("javascript", "JavaScript"),
    ProjectChoice("typescript", "TypeScript"), ProjectChoice("python", "Python"),
    ProjectChoice("cpp", "C++"), ProjectChoice("c", "C"), ProjectChoice("rust", "Rust"),
    ProjectChoice("go", "Go"), ProjectChoice("dart", "Dart"), ProjectChoice("swift", "Swift"),
    ProjectChoice("csharp", "C#"), ProjectChoice("objective-c", "Objective-C"),
    ProjectChoice("php", "PHP"), ProjectChoice("ruby", "Ruby"), ProjectChoice("lua", "Lua"),
    ProjectChoice("gdscript", "GDScript"), ProjectChoice("shell", "Shell / Bash"),
    ProjectChoice("sql", "SQL"), ProjectChoice("r", "R"), ProjectChoice("zig", "Zig"),
    ProjectChoice("scala", "Scala"), ProjectChoice("haskell", "Haskell"),
    ProjectChoice("elixir", "Elixir"), ProjectChoice("assembly", "Assembly"),
    ProjectChoice(PROJECT_OTHER, "Other language…"),
)
internal val projectTargets = listOf(
    ProjectChoice("unspecified", "Choose later"),
    ProjectChoice("android-phone", "Android phone"),
    ProjectChoice("android-tablet", "Android tablet / foldable"),
    ProjectChoice("android-tv", "Android TV"),
    ProjectChoice("wear", "Wear OS"),
    ProjectChoice("ios", "iPhone / iPad"),
    ProjectChoice("web", "Web browser"),
    ProjectChoice("windows", "Windows desktop"),
    ProjectChoice("linux", "Linux desktop"),
    ProjectChoice("macos", "macOS desktop"),
    ProjectChoice("desktop", "Cross-platform desktop"),
    ProjectChoice("server", "Server / backend"),
    ProjectChoice("embedded", "Embedded / IoT"),
    ProjectChoice("multi", "Multiple platforms"),
    ProjectChoice(PROJECT_OTHER, "Other target…"),
)

internal data class ProjectSetup(
    val framework: String = "none",
    val language: String = "unspecified",
    val target: String = "unspecified",
    val customFramework: String = "",
    val customLanguage: String = "",
    val customTarget: String = "",
    val template: ProjectStarter = ProjectStarter.EMPTY,
) {
    private val frameworkChoice get() = projectFrameworks.firstOrNull { it.id == framework }
    private val languageChoice get() = projectLanguages.firstOrNull { it.id == language }
    private val targetChoice get() = projectTargets.firstOrNull { it.id == target }

    val valid: Boolean
        get() = frameworkChoice != null && languageChoice != null && targetChoice != null &&
            (framework != PROJECT_OTHER || validCustom(customFramework)) &&
            (language != PROJECT_OTHER || validCustom(customLanguage)) &&
            (target != PROJECT_OTHER || validCustom(customTarget))

    val frameworkLabel: String get() = if (framework == PROJECT_OTHER) customFramework.trim() else frameworkChoice?.label.orEmpty()
    val languageLabel: String get() = if (language == PROJECT_OTHER) customLanguage.trim() else languageChoice?.label.orEmpty()
    val targetLabel: String get() = if (target == PROJECT_OTHER) customTarget.trim() else targetChoice?.label.orEmpty()

    val starter: ProjectStarter
        get() {
            if (!valid) return ProjectStarter.EMPTY
            val choice = frameworkChoice ?: return ProjectStarter.EMPTY
            if (choice.starter == ProjectStarter.EMPTY || language != choice.language) return ProjectStarter.EMPTY
            val compatible = when (choice.starter) {
                ProjectStarter.ANDROID -> target in setOf("android-phone", "android-tablet")
                ProjectStarter.CPP -> target in setOf("linux", "desktop", "windows", "macos", "server")
                ProjectStarter.NODE -> target in setOf("server", "linux", "desktop", "windows", "macos")
                else -> target == choice.target
            }
            if (!compatible) return ProjectStarter.EMPTY
            return if (framework == "android" && (template.activityTemplate != null || template == ProjectStarter.APP_FACTORY))
                template else choice.starter
        }

    val hasSelection get() = framework != "none" || language != "unspecified" || target != "unspecified"
    val hint: String
        get() = when {
            !valid -> "Enter each custom choice before creating the project."
            starter != ProjectStarter.EMPTY -> starter.hint
            hasSelection -> "Planning-only project: no bundled runnable starter matches this selection. AstraCode saves your stack and target so you can add source files or initialize the framework with a compatible toolchain." +
                if (framework in setOf("flutter", "react-native") && target in setOf("android-phone", "android-tablet") &&
                    language == frameworkChoice?.language) " Runtime can initialize this unchanged plan after you review the external framework command." else ""
            else -> "Start with an empty private folder."
        }

    fun chooseFramework(id: String): ProjectSetup {
        val choice = projectFrameworks.first { it.id == id }
        return copy(framework = id, language = choice.language, target = choice.target, template = ProjectStarter.EMPTY)
    }

    /** Called for a fresh, unpublished private workspace only. */
    fun populate(files: FileManagementSystem, assets: AssetManager,displayName:String?=null) {
        require(valid) { "Complete all project choices" }
        val projectName=displayName?.let{require(projectNameProblem(it)==null);it.trim()}
        require(files.listDirectory().isEmpty()) { "Choose a new workspace for this project" }
        starter.populate(files, assets,projectName)
        if (!hasSelection) return
        // Record actual selections for the developer and AI, including the difference between
        // a locally bundled source starter and an uninitialized framework/target.
        files.writeText(PROJECT_META_PATH, metaText(projectName))
        if (starter == ProjectStarter.EMPTY) files.writeText("README.md", planningReadme())
    }

    internal fun metaText(initialProjectName:String?=null) = JSONObject().put("framework", frameworkLabel).put("language", languageLabel)
        .put("target", targetLabel).put("starter", starter.name)
        .put("bundledStarter", starter != ProjectStarter.EMPTY)
        .put("schema", 1).apply{
            // Preserve byte-exact generated planning metadata so an existing
            // reviewed external framework initializer remains valid.
            if(starter!=ProjectStarter.EMPTY&&initialProjectName!=null){
                require(projectNameProblem(initialProjectName)==null)
                put("initialProjectName",initialProjectName.trim())
            }
        }.toString(2) + "\n"

    internal fun planningReadme(): String {
        require(valid && hasSelection && starter == ProjectStarter.EMPTY)
        return "# Project setup\n\n" +
            "Framework: " + frameworkLabel + "\nLanguage: " + languageLabel +
            "\nTarget: " + targetLabel + "\n\n" +
            "This workspace records the selected stack; it does not yet contain generated framework code. " +
            "Add or import source files, then initialize and verify the required compatible toolchain. " +
            "Creating this project did not install dependencies, execute commands, or contact a service.\n"
    }

    companion object {
        private fun validCustom(value: String) =
            value.trim().length in 1..80 && value.length <= 80 && value.none(Char::isISOControl)

        fun fromStarter(starter: ProjectStarter): ProjectSetup = when (starter) {
            ProjectStarter.EMPTY -> ProjectSetup()
            ProjectStarter.WEB -> ProjectSetup().chooseFramework("web")
            ProjectStarter.CPP -> ProjectSetup().chooseFramework("cpp")
            ProjectStarter.NODE -> ProjectSetup().chooseFramework("node")
            ProjectStarter.PYTHON -> ProjectSetup().chooseFramework("flask")
            else -> ProjectSetup().chooseFramework("android").copy(template = starter)
        }
    }
}

/** Only the original generated planning files for a matching Android framework may be
 * present. An edited guide, extra file, symlink, or changed target fails closed.
 */
internal fun frameworkStarterGuard(files: FileManagementSystem, profile: DevProfile): FrameworkStarterGuard? {
    val entries = files.listDirectory().map { it.name }.toSet()
    if (entries.isEmpty()) return FrameworkStarterGuard(emptyMap())
    val framework = when (profile) {
        DevProfile.FLUTTER -> "flutter"
        DevProfile.REACT -> "react-native"
        else -> return null
    }
    val required = setOf(PROJECT_META_PATH, "README.md")
    if (entries != required && entries != required + ".gitignore") return null
    val actual = entries.associateWith { path ->
        runCatching { files.readBytesBounded(path, 8192).toString(Charsets.UTF_8) }.getOrNull()
            ?: return null
    }
    for (target in listOf("android-phone", "android-tablet")) {
        val setup = ProjectSetup().chooseFramework(framework).copy(target = target)
        val expected = buildMap {
            put(PROJECT_META_PATH, setup.metaText())
            put("README.md", setup.planningReadme())
            if (".gitignore" in entries) put(".gitignore", PROJECT_DEFAULT_IGNORE)
        }
        if (actual == expected && expected.all { (path, body) ->
                runCatching { files.readBytesBounded(path, 8192).contentEquals(body.toByteArray(Charsets.UTF_8)) }.getOrDefault(false)
            }) return FrameworkStarterGuard(expected)
    }
    return null
}

/** The same reviewed inventory is checked by the actual terminal process after any
 * additional command permission dialogs. No generated or user file is deleted. */
internal data class FrameworkStarterGuard(val expected: Map<String,String>) {
    init {
        require(expected.isEmpty() || expected.keys == setOf(PROJECT_META_PATH, "README.md") ||
            expected.keys == setOf(PROJECT_META_PATH, "README.md", ".gitignore"))
    }
    fun shellPrelude(): String = buildString {
        appendLine("set -eu")
        appendLine("for astra_entry in ./* ./.[!.]* ./..?*; do")
        appendLine("  if [ ! -e \"\$astra_entry\" ] && [ ! -L \"\$astra_entry\" ]; then continue; fi")
        if (expected.isNotEmpty()) {
            appendLine("  case \"\$astra_entry\" in")
            appendLine("    " + expected.keys.sorted().joinToString("|") { "./" + it } + ") continue ;;")
            appendLine("  esac")
        }
        appendLine("  echo 'Workspace changed; starter generation stopped.' >&2; exit 29")
        appendLine("done")
        expected.toSortedMap().forEach { (path, body) ->
            val hash = MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            appendLine("test -f './" + path + "' && test ! -L './" + path + "' || exit 29")
            appendLine("printf '%s  %s\\n' '" + hash + "' './" + path + "' | sha256sum -c - || exit 29")
        }
    }
}

/** Discover only the exact planning metadata produced by the creation UI.
 * A readable plan may be retained after initialization or a manual edit, but
 * only an unchanged complete plan is eligible for automatic generation.
 */
internal data class SelectedFrameworkPlan(
    val profile: DevProfile, val setup: ProjectSetup, val guard: FrameworkStarterGuard?
)

internal fun selectedFrameworkPlan(files: FileManagementSystem): SelectedFrameworkPlan? {
    val raw = runCatching { files.readBytesBounded(PROJECT_META_PATH, 8192) }.getOrNull() ?: return null
    for ((profile, framework) in listOf(DevProfile.FLUTTER to "flutter", DevProfile.REACT to "react-native")) {
        for (target in listOf("android-phone", "android-tablet")) {
            val setup = ProjectSetup().chooseFramework(framework).copy(target = target)
            if (!raw.contentEquals(setup.metaText().toByteArray(Charsets.UTF_8))) continue
            val guard = frameworkStarterGuard(files, profile)?.takeIf { it.expected.isNotEmpty() }
            return SelectedFrameworkPlan(profile, setup, guard)
        }
    }
    return null
}
