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
    fun populate(files: FileManagementSystem, assets: AssetManager) {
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
        populateAt(files,assets,"")
    }

    internal fun populateAt(files: FileManagementSystem, assets: AssetManager, prefix:String,displayTitle:String=title) {
        require(this != APP_FACTORY && this != EMPTY && this != PYTHON)
        require(prefix.isEmpty()||prefix.matches(Regex("products/[a-z][a-z0-9_-]{0,31}/")))
        require(displayTitle.length in 1..80&&displayTitle.first().isLetterOrDigit()&&displayTitle.none(Char::isISOControl))
        val androidBased = this == ANDROID || activityTemplate != null
        val base = if (androidBased) "android" else name.lowercase()
        val data = assets.open("starters/$base.json").bufferedReader().use { JSONObject(it.readText()) }
        require(data.length() in 1..20)
        for (path in data.keys()) {
            val original = data.getString(path)
            val text = when {
                androidBased && path == "app/build.gradle.kts" -> {
                    val suffix = java.util.UUID.randomUUID().toString().take(8)
                    original.replace("applicationId = \"dev.astra.starter\"", "applicationId = \"dev.astra.starter.p$suffix\"")+(if(activityTemplate!=null)"\n\ndependencies { testImplementation(\"junit:junit:4.13.2\") }\n" else "")
                }
                activityTemplate != null && path == "app/src/main/AndroidManifest.xml" -> original
                    .replace("First app",displayTitle.replace("&","&amp;").replace("\"","&quot;").replace("<","&lt;").replace(">","&gt;")).replace(".MainActivity",".$activityTemplate")
                activityTemplate != null && path.endsWith("/MainActivity.kt") ->
                    assets.open("starter-products/$activityTemplate.kt").bufferedReader().use { it.readText() }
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
            for (path in listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
                require(!files.exists(prefix+path));assets.open("starter-wrapper/$path").use { files.writeBytes(prefix+path, it.readBytes()) }
            }
        }
    }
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
