package com.example.quickreply

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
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
    private var mode = 0 // 0 letters, 1 symbols, 2 emoji
    private lateinit var info: TextView
    private lateinit var sugg: LinearLayout
    private lateinit var keysBox: LinearLayout
    private var shiftBtn: Button? = null
    private val letters = mutableListOf<Button>()

    private val BG = 0xFFEEF0F8.toInt()
    private val WHITE = 0xFFFFFFFF.toInt()
    private val SPECIAL = 0xFFDCE1F5.toInt()
    private val TXT = 0xFF1F1F2A.toInt()
    private val MUTED = 0xFF6B6B78.toInt()
    private val ACCENT = 0xFFC2410C.toInt()

    private val emojis = listOf(
        listOf("😀", "😂", "🤣", "😊", "😍", "😘", "😎", "🤔"),
        listOf("😅", "😭", "😢", "😡", "👍", "👎", "🙏", "👏"),
        listOf("💪", "🔥", "✨", "🎉", "❤️", "💔", "😴", "🤝"),
        listOf("😉", "🙄", "😬", "🤗", "😇", "🥰", "😜", "🤩")
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun say(t: String) { info.text = t }

    private fun shape(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(8).toFloat() }
    private fun pressedFor(fill: Int) = when (fill) { WHITE -> 0xFFD5D9EA.toInt(); BG -> 0xFFDCE1F5.toInt(); else -> 0xFFC3C9E8.toInt() }

    private fun key(t: String, fill: Int, tc: Int = TXT, size: Float = 20f, onClick: () -> Unit): Button = Button(this).apply {
        text = t; isAllCaps = false; textSize = size; setTextColor(tc)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), shape(pressedFor(fill)))
            addState(intArrayOf(), shape(fill))
        }
        stateListAnimator = null
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(0, 0, 0, 0)
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onClick() }
    }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun kw(w: Float) = LinearLayout.LayoutParams(0, dp(46), w).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(dp(3), dp(4), dp(3), dp(6)) }
        info = TextView(this).apply { setTextColor(MUTED); textSize = 12f; text = "Hinglish likho, phir English dabao"; setPadding(dp(6), 0, dp(6), 0) }
        sugg = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info); root.addView(sugg)

        val bar = row()
        bar.addView(key("English", WHITE, ACCENT, 15f) { translate() }.also { it.setTypeface(null, Typeface.BOLD) }, kw(2f))
        bar.addView(key("Reply", WHITE, ACCENT, 15f) { suggest() }.also { it.setTypeface(null, Typeface.BOLD) }, kw(2f))
        val toneBtn = key(tones[0], WHITE, TXT, 15f) {}
        toneBtn.setOnClickListener { toneIdx = (toneIdx + 1) % tones.size; toneBtn.text = tones[toneIdx] }
        bar.addView(toneBtn, kw(2f))
        bar.addView(key("\uD83C\uDF10", WHITE, TXT, 18f) { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }, kw(1f))
        root.addView(bar)

        keysBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(keysBox)
        render()
        autoShift()
        return root
    }

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        if (::sugg.isInitialized) sugg.removeAllViews()
        if (::keysBox.isInitialized) { mode = 0; render(); autoShift() }
    }

    private fun spacer(w: Float) = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, w) }

    private fun keyRow(keys: String, pad: Float = 0f, lead: View? = null, trail: View? = null): LinearLayout {
        val r = row()
        if (pad > 0f) r.addView(spacer(pad))
        lead?.let { r.addView(it, kw(1.5f)) }
        keys.forEach { ch ->
            val b = key(ch.toString(), WHITE, TXT, if (ch.isDigit()) 18f else 21f) { type(ch) }
            if (ch.isLetter()) letters.add(b)
            r.addView(b, kw(1f))
        }
        trail?.let { r.addView(it, kw(1.5f)) }
        if (pad > 0f) r.addView(spacer(pad))
        return r
    }

    private fun backKey(): Button {
        val b = key("\u232B", SPECIAL, TXT, 20f) {}
        val h = Handler(Looper.getMainLooper())
        lateinit var rep: Runnable
        rep = Runnable { del(); h.postDelayed(rep, 50) }
        b.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { v.isPressed = true; v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); del(); h.postDelayed(rep, 400) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; h.removeCallbacks(rep) }
            }
            true
        }
        return b
    }

    private fun del() { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); autoShift() }

    private fun enter() {
        val ei = currentInputEditorInfo
        val a = (ei?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((ei?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noEnter && a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED) currentInputConnection?.performEditorAction(a)
        else currentInputConnection?.commitText("\n", 1)
        autoShift()
    }

    private fun bottomRow(first: String, firstMode: Int): LinearLayout {
        val r = row()
        r.addView(key(first, SPECIAL, TXT, 15f) { mode = firstMode; render(); autoShift() }, kw(1.5f))
        r.addView(key(",", SPECIAL) { commit(",") }, kw(1f))
        r.addView(key("\uD83D\uDE0A", WHITE, TXT, 20f) { mode = 2; render() }, kw(1f))
        r.addView(key("Hinglish", WHITE, MUTED, 16f) { commit(" ") }, kw(5f))
        r.addView(key(".", SPECIAL) { commit(".") }, kw(1f))
        r.addView(key("\u21B5", SPECIAL, TXT, 22f) { enter() }, kw(1.5f))
        return r
    }

    private fun render() {
        keysBox.removeAllViews(); letters.clear(); shiftBtn = null
        when (mode) {
            0 -> {
                keysBox.addView(keyRow("1234567890"))
                keysBox.addView(keyRow("qwertyuiop"))
                keysBox.addView(keyRow("asdfghjkl", 0.5f))
                val sb = key("\u21E7", SPECIAL, TXT, 22f) {}
                sb.setOnClickListener { shift = !shift; refresh() }
                shiftBtn = sb
                keysBox.addView(keyRow("zxcvbnm", 0f, sb, backKey()))
                keysBox.addView(bottomRow("?123", 1))
            }
            1 -> {
                keysBox.addView(keyRow("1234567890"))
                keysBox.addView(keyRow("@#$%&-+()/"))
                keysBox.addView(keyRow("*\"':;!?_", 0f, null, backKey()))
                keysBox.addView(bottomRow("ABC", 0))
            }
            else -> {
                emojis.forEach { line ->
                    val r = row()
                    line.forEach { e -> r.addView(key(e, BG, TXT, 24f) { commit(e) }, kw(1f)) }
                    keysBox.addView(r)
                }
                val r = row()
                r.addView(key("ABC", SPECIAL, TXT, 15f) { mode = 0; render(); autoShift() }, kw(1.5f))
                r.addView(key("Hinglish", WHITE, MUTED, 16f) { commit(" ") }, kw(5f))
                r.addView(backKey(), kw(1.5f))
                keysBox.addView(r)
            }
        }
        refresh()
    }

    private fun refresh() {
        letters.forEach { it.text = if (shift) it.text.toString().uppercase() else it.text.toString().lowercase() }
        shiftBtn?.text = if (shift) "\u2B06" else "\u21E7"
    }

    private fun autoShift() {
        val b = currentInputConnection?.getTextBeforeCursor(3, 0)?.toString() ?: ""
        shift = b.isEmpty() || b.endsWith("\n") || Regex("[.!?]\\s$").containsMatchIn(b)
        if (::keysBox.isInitialized) refresh()
    }

    private fun commit(s: String) { currentInputConnection?.commitText(s, 1); autoShift() }

    private fun type(c: Char) {
        val s = if (shift && c.isLetter()) c.uppercaseChar().toString() else c.toString()
        currentInputConnection?.commitText(s, 1)
        autoShift()
    }

    private fun fieldText(): Pair<String, String> {
        val ic = currentInputConnection ?: return "" to ""
        return (ic.getTextBeforeCursor(3000, 0)?.toString() ?: "") to (ic.getTextAfterCursor(3000, 0)?.toString() ?: "")
    }

    private fun replaceAll(t: String) {
        val ic = currentInputConnection ?: return
        val (b, a) = fieldText()
        ic.beginBatchEdit(); ic.deleteSurroundingText(b.length, a.length); ic.commitText(t, 1); ic.endBatchEdit()
        autoShift()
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
                val rb = key(rep, WHITE, TXT, 15f) { replaceAll(rep); sugg.removeAllViews(); say("Ho gaya \u2713") }
                rb.isSingleLine = false; rb.gravity = Gravity.START or Gravity.CENTER_VERTICAL; rb.setPadding(dp(12), dp(8), dp(12), dp(8))
                sugg.addView(rb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
            }
        }
    }
}
