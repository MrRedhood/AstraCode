package com.astracode.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class BuildRecord(
    val id: String,
    val profile: PhoneBuild,
    val started: Long,
    val outcome: String,
    val artifact: String? = null,
)

/** Records outcomes, never the console text or commands. Only the last successful binary is cached. */
internal class BuildHistory(context: Context, private val workspace: String) {
    private val prefs = context.getSharedPreferences("phone_builds", Context.MODE_PRIVATE)
    private val cache = context.cacheDir
    var records by mutableStateOf(load())
        private set

    private fun load(): List<BuildRecord> = runCatching {
        val list = JSONArray(prefs.getString(workspace, "[]") ?: "[]")
        (0 until minOf(list.length(), 12)).map { index ->
            val row = list.getJSONObject(index)
            BuildRecord(row.getString("id"), PhoneBuild.valueOf(row.getString("profile")),
                row.getLong("started"), row.getString("outcome").let { if (it == "Running") "Interrupted" else it },
                row.optString("file", "").takeIf { it.isNotEmpty() })
        }
    }.getOrDefault(emptyList())

    private fun cacheFile(name: String?): File? {
        if (name == null || !name.matches(Regex("debug-[A-Za-z0-9_-]+[.](apk|aab)"))) return null
        return File(cache, name).takeIf { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
    }

    fun recentArtifact(): File? = cacheFile(records.firstNotNullOfOrNull { it.artifact })

    private fun replace(next: List<BuildRecord>) {
        val list = JSONArray()
        val kept = next.take(12)
        kept.forEach {
            list.put(JSONObject().put("id", it.id).put("profile", it.profile.name).put("started", it.started)
                .put("outcome", it.outcome).put("file", it.artifact.orEmpty()))
        }
        prefs.edit().putString(workspace, list.toString()).apply()
        records.mapNotNull { it.artifact }.filter { name -> kept.none { it.artifact == name } }
            .forEach { cacheFile(it)?.delete() }
        records = kept
    }

    fun start(profile: PhoneBuild): BuildRecord {
        val record = BuildRecord(UUID.randomUUID().toString(), profile, System.currentTimeMillis(), "Running")
        replace(listOf(record) + records)
        return record
    }

    fun finish(record: BuildRecord, outcome: String, artifact: File?) {
        replace(records.map {
            when {
                it.id == record.id -> it.copy(outcome = outcome, artifact = artifact?.name)
                artifact != null -> it.copy(artifact = null)
                else -> it
            }
        })
    }

    fun clear() = replace(emptyList())
}

private const val BUILD_CHANNEL = "phone-build-results"

internal fun notifyBuildFinished(context: Context, profile: PhoneBuild, outcome: String) {
    if (!context.getSharedPreferences("task_alerts", Context.MODE_PRIVATE).getBoolean("builds", false)) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    if (!manager.areNotificationsEnabled()) return
    runCatching {
        manager.createNotificationChannel(NotificationChannel(BUILD_CHANNEL, "Build results", NotificationManager.IMPORTANCE_DEFAULT))
        val resume = Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(context, 0, resume, PendingIntent.FLAG_IMMUTABLE)
        manager.notify(312, Notification.Builder(context, BUILD_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle("AstraCode · " + profile.label).setContentText(outcome)
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

@Composable
internal fun BuildHistorySection(history: BuildHistory) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("task_alerts", Context.MODE_PRIVATE) }
    var alerts by remember { mutableStateOf(prefs.getBoolean("builds", false) &&
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true) }
    var expanded by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    fun update(value: Boolean) {
        prefs.edit().putBoolean("builds", value).apply()
        alerts = value
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { update(it) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Build notifications", Modifier.weight(1f))
        Switch(alerts, {
            if (it && Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else update(it)
        })
    }
    if (history.records.isNotEmpty()) {
        TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide build history" else "Build history") }
        if (expanded) {
            val formatter = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
            history.records.forEach { row ->
                Text(row.profile.label + " · " + row.outcome, style = MaterialTheme.typography.bodyMedium)
                Note(formatter.format(Date(row.started)))
                Spacer(Modifier.height(3.dp))
            }
            TextButton({ clearing = true }) { Text("Clear history") }
        }
    }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text("Clear build history?") },
        text = { Text("Removes local records and the cached output for this project. Exported files are kept.") },
        confirmButton = { TextButton({ history.clear(); clearing = false }) { Text("Clear") } },
        dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } })
}
