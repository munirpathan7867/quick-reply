package com.example.quickreply

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val p = getSharedPreferences("p", 0)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 80, 40, 40) }
        fun tv(t: String) = TextView(this).apply { text = t; textSize = 16f; setPadding(0, 20, 0, 8) }
        col.addView(tv("1) Free Gemini key daalo (aistudio.google.com/apikey, card nahi chahiye)"))
        val et = EditText(this).apply {
            hint = "AIza..."; setText(p.getString("key", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        col.addView(et)
        val em = EditText(this).apply { hint = "Model (khali = gemini-flash-latest)"; setText(p.getString("model", "")) }
        col.addView(em)
        col.addView(Button(this).apply {
            text = "Save"
            setOnClickListener { p.edit().putString("key", et.text.toString().trim()).putString("model", em.text.toString().trim()).apply(); Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show() }
        })
        col.addView(tv("2) Bolke likhne ke liye Mic permission do"))
        col.addView(Button(this).apply { text = "Mic permission"; setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) } })
        col.addView(tv("3) Keyboard ON karo (list me Quick Reply)"))
        col.addView(Button(this).apply { text = "Keyboard settings"; setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) } })
        col.addView(tv("4) Kisi bhi app me keyboard chuno"))
        col.addView(Button(this).apply {
            text = "Keyboard chuno"
            setOnClickListener { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }
}
