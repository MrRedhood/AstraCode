package com.astracode.app

import android.content.res.AssetManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import org.json.JSONObject

internal enum class ProjectStarter(val title: String, val hint: String) {
    EMPTY("Empty", ""),
    ANDROID("Android", "Kotlin · JDK 17 and Android SDK 36 · Build → Debug APK"),
    WEB("Web", "HTML and CSS · Open Preview to see index.html"),
    CPP("C++", "Install C / C++ in Toolchains · Build → CMake"),
    NODE("Node.js", "Install Node.js in Toolchains · Build → npm ci & build");

    /** Called only for an unpublished, newly allocated private workspace. */
    fun populate(files: FileManagementSystem, assets: AssetManager) {
        if (this == EMPTY) return
        require(files.listDirectory().isEmpty()) { "Choose a new workspace for this project" }
        val data = assets.open("starters/${name.lowercase()}.json").bufferedReader().use { JSONObject(it.readText()) }
        require(data.length() in 1..20)
        for (path in data.keys()) {
            val original = data.getString(path)
            val text = if (this == ANDROID && path == "app/build.gradle.kts") {
                val suffix = java.util.UUID.randomUUID().toString().take(8)
                original.replace("applicationId = \"dev.astra.starter\"", "applicationId = \"dev.astra.starter.p$suffix\"")
            } else original
            files.writeText(path, text)
        }
        if (this == ANDROID) {
            for (path in listOf("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties")) {
                assets.open("starter-wrapper/$path").use { files.writeBytes(path, it.readBytes()) }
            }
        }
    }
}

@Composable
internal fun StarterChooser(value: ProjectStarter, choose: (ProjectStarter) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ProjectStarter.entries.forEach { starter ->
            FilterChip(value == starter, { choose(starter) }, { Text(starter.title) },
                modifier = Modifier.testTag("starter-" + starter.name))
        }
    }
    if (value.hint.isNotEmpty()) Note(value.hint)
}
