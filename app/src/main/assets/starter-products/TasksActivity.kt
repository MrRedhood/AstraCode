package dev.astra.starter

import android.app.Activity
import android.os.Bundle
import android.text.InputFilter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

internal fun openTaskCount(values:List<Boolean>):Int=values.count{!it}

class TasksActivity : Activity() {
    private data class Task(val label: String, var done: Boolean)
    private val tasks = mutableListOf<Task>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val prefs = getSharedPreferences("tasks",MODE_PRIVATE)
        val restored = runCatching { JSONArray(prefs.getString("entries","[]") ?: "[]") }.getOrDefault(JSONArray())
        for (index in 0 until minOf(restored.length(),100)) {
            val item = restored.optJSONObject(index) ?: continue
            val label = item.optString("label").take(200)
            if (label.isNotBlank()) tasks += Task(label,item.optBoolean("done"))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (16 * resources.displayMetrics.density).toInt()
            setPadding(inset,inset,inset,inset)
        }
        root.addView(TextView(this).apply { text = "Offline Tasks"; textSize = 25f })
        val entry = EditText(this).apply { hint = "New task"; filters = arrayOf(InputFilter.LengthFilter(200)) }
        root.addView(entry)
        val status = TextView(this)
        val entries = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun save() {
            val json = JSONArray()
            tasks.forEach { json.put(JSONObject().put("label",it.label).put("done",it.done)) }
            prefs.edit().putString("entries",json.toString()).apply()
            status.text = openTaskCount(tasks.map{it.done}).toString() + " open tasks"
        }
        fun render() {
            entries.removeAllViews()
            tasks.forEach { task ->
                entries.addView(CheckBox(this).apply {
                    text = task.label
                    isChecked = task.done
                    setOnCheckedChangeListener { _, checked -> task.done = checked; save() }
                })
            }
            status.text = openTaskCount(tasks.map{it.done}).toString() + " open tasks"
        }
        root.addView(Button(this).apply {
            text = "Add task"
            setOnClickListener {
                val label = entry.text.toString().trim()
                if (label.isEmpty()) { entry.error = "Type a task"; return@setOnClickListener }
                if (tasks.size >= 100) { entry.error = "Remove completed tasks first"; return@setOnClickListener }
                tasks += Task(label,false)
                entry.setText("")
                save()
                render()
            }
        })
        root.addView(ScrollView(this).apply { addView(entries) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Remove completed"
            setOnClickListener { tasks.removeAll { it.done }; save(); render() }
        })
        render()
        setContentView(root)
    }
}
