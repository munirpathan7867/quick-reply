package com.example.quickreply

import android.content.ClipboardManager
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class ReplyKeyboardService : InputMethodService() {
    private val tones = listOf("casual", "friendly", "formal", "short", "funny")
    private var toneIdx = 0
    private var shift = false
    private lateinit var info: TextView
    private lateinit var sugg: LinearLayout
    private val letters = mutableListOf<Button>()
    private val dark = 0xFF3A3834.toInt()
    private val orange = 0xFFF97316.toInt()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun say(t: String) { info.text = t }

    private fun btn(t: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(0xFFFFFFFF.toInt()); setBackgroundColor(color)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(4, 4, 4, 4)
        setOnClickListener { onClick() }
    }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun kw(w: Float) = LinearLayout.LayoutParams(0, dp(46), w).apply { setMargins(3, 3, 3, 3) }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF1F1E1B.toInt()); setPadding(4, 4, 4, 4) }
        info = TextView(this).apply { setTextColor(0xFFA09D94.toInt()); textSize = 12f; text = "Hinglish likho, phir English dabao" }
        sugg = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info); root.addView(sugg)

        val act = row()
        act.addView(btn("English", orange) { translate() }, kw(2f))
        act.addView(btn("Reply", orange) { suggest() }, kw(2f))
        val toneBtn = btn(tones[0], dark) {}
        toneBtn.setOnClickListener { toneIdx = (toneIdx + 1) % tones.size; toneBtn.text = tones[toneIdx] }
        act.addView(toneBtn, kw(2f))
        act.addView(btn("\uD83C\uDF10", dark) { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }, kw(1f))
        root.addView(act)

        root.addView(keyRow("1234567890"))
        root.addView(keyRow("qwertyuiop"))
        root.addView(keyRow("asdfghjkl"))
        val shiftBtn = btn("\u21E7", dark) {}
        shiftBtn.setOnClickListener { shift = !shift; refresh() }
        root.addView(keyRow("zxcvbnm", shiftBtn, btn("\u232B", dark) { currentInputConnection?.deleteSurroundingText(1, 0) }))
        val bottom = row()
        bottom.addView(btn(",", dark) { type(',') }, kw(1f))
        bottom.addView(btn("space", dark) { type(' ') }, kw(5f))
        bottom.addView(btn(".", dark) { type('.') }, kw(1f))
        bottom.addView(btn("?", dark) { type('?') }, kw(1f))
        bottom.addView(btn("\u23CE", dark) { currentInputConnection?.commitText("\n", 1) }, kw(1.5f))
        root.addView(bottom)
        return root
    }

    private fun keyRow(keys: String, lead: View? = null, trail: View? = null): LinearLayout {
        val r = row()
        lead?.let { r.addView(it, kw(1.4f)) }
        keys.forEach { ch ->
            val b = btn(ch.toString(), dark) { type(ch) }
            if (ch.isLetter()) letters.add(b)
            r.addView(b, kw(1f))
        }
        trail?.let { r.addView(it, kw(1.4f)) }
        return r
    }

    private fun refresh() { letters.forEach { it.text = if (shift) it.text.toString().uppercase() else it.text.toString().lowercase() } }

    private fun type(c: Char) {
        val s = if (shift && c.isLetter()) c.uppercaseChar().toString() else c.toString()
        currentInputConnection?.commitText(s, 1)
        if (shift) { shift = false; refresh() }
    }

    private fun fieldText(): Pair<String, String> {
        val ic = currentInputConnection ?: return "" to ""
        return (ic.getTextBeforeCursor(3000, 0)?.toString() ?: "") to (ic.getTextAfterCursor(3000, 0)?.toString() ?: "")
    }

    private fun replaceAll(t: String) {
        val ic = currentInputConnection ?: return
        val (b, a) = fieldText()
        ic.beginBatchEdit(); ic.deleteSurroundingText(b.length, a.length); ic.commitText(t, 1); ic.endBatchEdit()
    }

    private var lastErr = ""

    private fun ask(prompt: String, done: (String?) -> Unit) {
        val p = getSharedPreferences("p", 0)
        val key = p.getString("key", "") ?: ""
        val model = (p.getString("model", "") ?: "").ifBlank { "gemini-flash-latest" }
        if (key.isBlank()) { say("Pehle Quick Reply app me free Gemini key daalo"); return }
        say("Soch raha hu\u2026")
        thread {
            val out = try {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 30000; c.doOutput = true
                c.setRequestProperty("x-goog-api-key", key)
                c.setRequestProperty("content-type", "application/json")
                val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val ok = c.responseCode in 200..299
                val s = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
                if (ok) JSONObject(s).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
                else { lastErr = "HTTP ${c.responseCode}"; null }
            } catch (e: Exception) { lastErr = e.javaClass.simpleName; null }
            Handler(Looper.getMainLooper()).post { done(out) }
        }
    }

    private fun translate() {
        val (b, a) = fieldText()
        val t = (b + a).trim()
        if (t.isEmpty()) { say("Pehle Hinglish likho"); return }
        sugg.removeAllViews()
        ask("Translate this chat message (Hinglish/Hindi/English mix) into natural, fluent English as a real person would text it on WhatsApp, Discord or Instagram. Tone: ${tones[toneIdx]}. Keep the meaning and personal voice. Output ONLY the final message, nothing else.\n\nMessage:\n$t") { r ->
            if (r == null) say("Error ($lastErr): key, model ya internet check karo") else { replaceAll(r); say("Ho gaya \u2713") }
        }
    }

    private fun suggest() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val msg = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: ""
        if (msg.isEmpty()) { say("Pehle jo message aaya use copy karo"); return }
        val (b, a) = fieldText()
        val want = (b + a).trim()
        sugg.removeAllViews()
        ask("Someone sent me this message:\n\"$msg\"\n\nWhat I want to say (Hinglish, may be empty): ${if (want.isEmpty()) "(nothing, suggest good replies yourself)" else want}\n\nWrite 3 different English replies I can send, matching their style. Tone: ${tones[toneIdx]}. Output ONLY the 3 replies separated by a line containing just ---") { r ->
            if (r == null) { say("Error ($lastErr): key, model ya internet check karo"); return@ask }
            say("Reply chuno")
            r.split(Regex("\\n\\s*---\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }.take(3).forEach { rep ->
                val rb = btn(rep, dark) { replaceAll(rep); sugg.removeAllViews(); say("Ho gaya \u2713") }
                rb.isSingleLine = false; rb.gravity = 0x03
                sugg.addView(rb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(3, 3, 3, 3) })
            }
        }
    }
}
