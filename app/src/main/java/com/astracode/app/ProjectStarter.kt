package com.astracode.app

import android.content.res.AssetManager
import com.astracode.filesystem.FileManagementSystem
import org.json.JSONObject

internal enum class ProjectStarter(val title: String, val hint: String, val activityTemplate: String? = null) {
    EMPTY("Empty", ""),
    ANDROID("Android", "Kotlin · JDK 17 and Android SDK 36 · Build → Debug APK"),
    OFFLINE_NOTES("Offline Notes", "Editable note with private on-device save · Kotlin", "NotesActivity"),
    OFFLINE_TASKS("Offline Tasks", "Persistent checklist with progress · Kotlin", "TasksActivity"),
    WEB("Web", "HTML and CSS · Open Preview to see index.html"),
    CPP("C++", "Install C / C++ in Toolchains · Build → CMake"),
    NODE("Node.js", "Install Node.js in Toolchains · Build → npm ci & build");

    /** Called only for an unpublished, newly allocated private workspace. */
    fun populate(files: FileManagementSystem, assets: AssetManager) {
        if (this == EMPTY) return
        require(files.listDirectory().isEmpty()) { "Choose a new workspace for this project" }
        val androidBased = this == ANDROID || activityTemplate != null
        val base = if (androidBased) "android" else name.lowercase()
        val data = assets.open("starters/$base.json").bufferedReader().use { JSONObject(it.readText()) }
        require(data.length() in 1..20)
        for (path in data.keys()) {
            val original = data.getString(path)
            val text = when {
                androidBased && path == "app/build.gradle.kts" -> {
                    val suffix = java.util.UUID.randomUUID().toString().take(8)
                    original.replace("applicationId = \"dev.astra.starter\"", "applicationId = \"dev.astra.starter.p$suffix\"")
                }
                activityTemplate != null && path == "app/src/main/AndroidManifest.xml" -> original
                    .replace("First app",title).replace(".MainActivity",".$activityTemplate")
                activityTemplate != null && path.endsWith("/MainActivity.kt") ->
                    assets.open("starter-products/$activityTemplate.kt").bufferedReader().use { it.readText() }
                else -> original
            }
            val destination = if (activityTemplate != null && path.endsWith("/MainActivity.kt"))
                path.substringBeforeLast('/') + "/$activityTemplate.kt" else path
            files.writeText(destination, text)
        }
        if (androidBased) {
            for (path in listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
                assets.open("starter-wrapper/$path").use { files.writeBytes(path, it.readBytes()) }
            }
        }
    }
}
