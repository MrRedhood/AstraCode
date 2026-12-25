package com.astracode.app

import android.content.res.AssetManager
import com.astracode.filesystem.FileManagementSystem
import org.json.JSONObject

internal enum class ProjectStarter(val title: String, val hint: String, val activityTemplate: String? = null) {
    EMPTY("Empty", ""),
    ANDROID("Android", "Kotlin · JDK 17 and Android SDK 36 · Build → Debug APK"),
    OFFLINE_NOTES("Offline Notes", "Editable note with private on-device save · Kotlin", "NotesActivity"),
    OFFLINE_TASKS("Offline Tasks", "Persistent checklist with progress · Kotlin", "TasksActivity"),
    OFFLINE_CALCULATOR("Offline Calculator", "Decimal arithmetic and local results · Kotlin", "CalculatorActivity"),
    OFFLINE_INVENTORY("Offline Inventory", "Persistent inventory quantities · Kotlin", "InventoryActivity"),
    APP_FACTORY("Offline App Factory", "Generate independent Android products from reusable offline templates"),
    WEB("Web", "HTML and CSS · Open Preview to see index.html"),
    CPP("C++", "Install C / C++ in Toolchains · Build → CMake"),
    NODE("Node.js", "Install Node.js in Toolchains · Build → npm ci & build"),
    PYTHON("Flask API", "Python · Flask API, SQLite and runnable tests. Install requirements with a compatible pip environment before testing.");

    /** Called only for an unpublished, newly allocated private workspace. */
    fun populate(files: FileManagementSystem, assets: AssetManager,displayName:String?=null) {
        val projectName=displayName?.let { require(projectNameProblem(it)==null);it.trim() }
        if (this == EMPTY) return
        require(files.listDirectory().isEmpty()) { "Choose a new workspace for this project" }
        if (this == PYTHON) {
            pythonBackendStarterFiles(assets).forEach { (path, text) -> files.writeText(path, text) }
            return
        }
        if (this == APP_FACTORY) {
            OFFLINE_NOTES.populateAt(files,assets,"products/notes/")
            OFFLINE_TASKS.populateAt(files,assets,"products/tasks/")
            files.writeText("README.md",factoryReadme)
            files.writeText("build-products.sh",factoryBuildScript)
            return
        }
        populateAt(files,assets,"",workspaceName=projectName)
    }

    internal fun populateAt(files: FileManagementSystem, assets: AssetManager, prefix:String,displayTitle:String=title,
        workspaceName:String?=null) {
        require(this != APP_FACTORY && this != EMPTY && this != PYTHON)
        require(prefix.isEmpty()||prefix.matches(Regex("products/[a-z][a-z0-9_-]{0,31}/")))
        require(displayTitle.length in 1..80&&displayTitle.first().isLetterOrDigit()&&displayTitle.none(Char::isISOControl))
        val projectName=workspaceName?.let{require(projectNameProblem(it)==null);it.trim()}
        val machineName=projectName?.let(::projectMachineSlug)
        val androidBased = this == ANDROID || activityTemplate != null
        val base = if (androidBased) "android" else name.lowercase()
        val data = assets.open("starters/$base.json").bufferedReader().use { JSONObject(it.readText()) }
        require(data.length() in 1..20)
        for (path in data.keys()) {
            val original = data.getString(path)
            val text = when {
                androidBased && path == "settings.gradle.kts" && machineName!=null ->
                    replaceStarterMarker(original,"rootProject.name = \"FirstApp\"","rootProject.name = \"$machineName\"")
                androidBased && path == "app/build.gradle.kts" -> {
                    val suffix = java.util.UUID.randomUUID().toString().take(8)
                    original.replace("applicationId = \"dev.astra.starter\"", "applicationId = \"dev.astra.starter.p$suffix\"")+(if(activityTemplate!=null)"\n\ndependencies { testImplementation(\"junit:junit:4.13.2\") }\n" else "")
                }
                androidBased && path == "app/src/main/AndroidManifest.xml" && projectName!=null -> {
                    val named=replaceStarterMarker(original,"android:label=\"First app\"",
                        "android:label=\"@string/$PROJECT_LABEL_RESOURCE_NAME\"")
                    if(activityTemplate!=null)named.replace(".MainActivity",".$activityTemplate") else named
                }
                activityTemplate != null && path == "app/src/main/AndroidManifest.xml" -> original
                    .replace("First app",displayTitle.replace("&","&amp;").replace("\"","&quot;").replace("<","&lt;").replace(">","&gt;")).replace(".MainActivity",".$activityTemplate")
                activityTemplate != null && path.endsWith("/MainActivity.kt") ->
                    assets.open("starter-products/$activityTemplate.kt").bufferedReader().use { it.readText() }
                this == WEB && path == "index.html" && projectName!=null -> {
                    val escaped=escapeProjectMarkup(projectName)
                    replaceStarterMarker(replaceStarterMarker(original,"<title>First page</title>","<title>$escaped</title>"),
                        "<p>01 / First page</p>","<p>01 / $escaped</p>")
                }
                this == NODE && projectName!=null && path in setOf("package.json","package-lock.json") ->
                    namedNodeStarterMetadata(original,projectName,path=="package-lock.json")
                this == CPP && path=="CMakeLists.txt"&&machineName!=null ->
                    replaceStarterMarker(original,"project(Hello LANGUAGES CXX)",
                        "project(astra_"+machineName.replace('-','_')+" LANGUAGES CXX)")
                else -> original
            }
            val destination = if (activityTemplate != null && path.endsWith("/MainActivity.kt"))
                path.substringBeforeLast('/') + "/$activityTemplate.kt" else path
            require(!files.exists(prefix+destination));files.writeText(prefix+destination, text)
        }
        if(activityTemplate!=null){
            val test=assets.open("starter-product-tests/"+activityTemplate+"Test.kt").bufferedReader().use{it.readText()}
            val testPath=prefix+"app/src/test/java/dev/astra/starter/"+activityTemplate+"Test.kt"
            require(!files.exists(testPath));files.writeText(testPath,test)
        }
        if (androidBased) {
            if(projectName!=null){
                val resource=prefix+PROJECT_LABEL_RESOURCE_PATH
                require(!files.exists(resource))
                files.writeText(resource,androidProjectLabelXml(projectName))
            }
            for (path in listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
                require(!files.exists(prefix+path));assets.open("starter-wrapper/$path").use { files.writeBytes(prefix+path, it.readBytes()) }
            }
        }
    }
}

private fun replaceStarterMarker(original:String,marker:String,replacement:String):String {
    val position=original.indexOf(marker)
    require(position>=0 && original.indexOf(marker,position+marker.length)<0){"Bundled starter template changed"}
    return original.replaceRange(position,position+marker.length,replacement)
}

internal val pythonBackendStarterPaths = listOf("server.py", "test_server.py", "requirements.txt", "deploy.yaml", "README.md")
internal fun pythonBackendStarterFiles(assets: AssetManager): Map<String,String> =
    pythonBackendStarterPaths.associateWith { name ->
        assets.open("backend/" + name.replace("README.md", "README.txt")).bufferedReader().use { it.readText() }
    }

internal val factoryReadme="""# Offline Android App Factory

Two independent native Kotlin product templates are ready for development:
- products/notes — private persistent notes
- products/tasks — persistent checklist with progress

Each has a unique application ID, an independent Gradle wrapper and a separate app source tree.
Use AstraCode AI to customize one product at a time, specifying its exact directory.
Review and run from the factory root in an authorized Android build environment:

    sh build-products.sh

The script builds both apps, runs their generated runnable unit tests sequentially and prints SHA-256 hashes of their fresh debug APKs.
Outputs: products/notes/app/build/outputs/apk/debug/app-debug.apk and products/tasks/app/build/outputs/apk/debug/app-debug.apk.
No signing key, publishing, or provider request is included. Install/test the artifacts separately.
""".trimIndent()
internal val factoryBuildScript="""#!/bin/sh
set -eu
for product in notes tasks; do
    (
        cd "products/DOLLARproduct"
        apk=app/build/outputs/apk/debug/app-debug.apk
        marker=$(mktemp)
        trap 'rm -f "DOLLARmarker"' EXIT
        sh gradlew --no-daemon --build-cache clean assembleDebug testDebugUnitTest
        test -s "DOLLARapk"
        test "DOLLARapk" -nt "DOLLARmarker"
        grep -Eq 'tests="[1-9][0-9]*"' app/build/test-results/testDebugUnitTest/TEST-*.xml
        printf '\nProduct %s complete: ' "DOLLARproduct"
        sha256sum "DOLLARapk"
    )
done
""".trimIndent().replace("DOLLAR","$")+"\n"
