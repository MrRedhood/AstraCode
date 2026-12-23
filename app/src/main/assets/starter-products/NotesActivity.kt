package dev.astra.starter

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputFilter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal fun checkedNote(text:String):String=text.also{require(it.length<=20000)}

class NotesActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val saved = getSharedPreferences("notes",MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (16 * resources.displayMetrics.density).toInt()
            setPadding(inset,inset,inset,inset)
        }
        root.addView(TextView(this).apply { text = "Offline Notes"; textSize = 25f })
        val status = TextView(this)
        val note = EditText(this).apply {
            hint = "Write a note"
            gravity = android.view.Gravity.TOP
            filters = arrayOf(InputFilter.LengthFilter(20000))
            setText(state?.getString("draft") ?: saved.getString("note",""))
        }
        note.id = NOTE_VIEW
        root.addView(note,LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(Button(this).apply {
            text = "Save note"
            setOnClickListener {
                saved.edit().putString("note",checkedNote(note.text.toString())).apply()
                status.text = "Saved on this device"
            }
        })
        root.addView(Button(this).apply {
            text = "Clear note"
            setOnClickListener {
                AlertDialog.Builder(this@NotesActivity).setTitle("Clear the saved note?")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Clear") { _,_ ->
                        saved.edit().remove("note").apply()
                        note.setText("")
                        status.text = "Note cleared"
                    }.show()
            }
        })
        root.addView(status)
        setContentView(root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("draft",findViewById<EditText>(NOTE_VIEW)?.text?.toString().orEmpty())
        super.onSaveInstanceState(outState)
    }

    private companion object { const val NOTE_VIEW = 1090 }
}
