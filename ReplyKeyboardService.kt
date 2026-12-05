package com.example.quickreply

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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
import android.widget.ScrollView
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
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
    private var shiftBtn: TextView? = null
    private val letters = mutableListOf<TextView>()
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var micBtn: TextView? = null
    private var speechLang = "hi-IN"

    private val BG = 0xFFEEF0F8.toInt()
    private val WHITE = 0xFFFFFFFF.toInt()
    private val SPECIAL = 0xFFDCE1F5.toInt()
    private val TXT = 0xFF1F1F2A.toInt()
    private val MUTED = 0xFF6B6B78.toInt()
    private val ACCENT = 0xFFC2410C.toInt()

    private val emojis: List<String> = "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 😋 😛 😜 🤪 😝 🤑 🤗 🤭 🤫 🤔 🤐 😐 😑 😶 😏 😒 🙄 😬 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🥵 🥶 🥴 😵 🤯 🤠 🥳 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 👿 💀 💩 🤡 👻 👽 🤖 👍 👎 👌 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 🖖 👋 🤝 👏 🙌 👐 🤲 🙏 💪 ❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 🔥 ✨ ⭐ 🌟 💯 💥 💫 💦 🎉 🎊 🎁 🎂 🏆 🥇 ✅ ❌ ⚡ ☀️ 🌙 🌈 ☔ ❄️ 🍕 🍔 🍟 🌭 🍿 🍩 🍪 🍫 🍰 ☕ 🍵 🍺 🥤 🍎 🍌 🍉 🍇 🍓 🐶 🐱 🐭 🐰 🦊 🐻 🐼 🐯 🦁 🐵 🐸 🐔 🐧 🦄 🐢 ⚽ 🏏 🎮 🎧 🎵 🎬 📱 💻 📷 💡 💰 🚗 🏍️ ✈️ 🏠 📞 🔔".split(" ").filter { it.isNotEmpty() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun say(t: String) { info.text = t }

    private fun shape(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(8).toFloat() }
    private fun pressedFor(fill: Int) = when (fill) { WHITE -> 0xFFD5D9EA.toInt(); BG -> 0xFFDCE1F5.toInt(); else -> 0xFFC3C9E8.toInt() }

    private fun key(t: String, fill: Int, tc: Int = TXT, size: Float = 20f, onClick: () -> Unit): TextView = TextView(this).apply {
        text = t; isAllCaps = false; textSize = size; setTextColor(tc); gravity = Gravity.CENTER
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), shape(pressedFor(fill)))
            addState(intArrayOf(), shape(fill))
        }
        stateListAnimator = null
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(0, 0, 0, 0)
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onClick() }
    }

    private fun fkey(t: String, fill: Int, tc: Int = TXT, size: Float = 20f, onDown: () -> Unit): TextView =
        key(t, fill, tc, size) {}.apply {
            setOnClickListener(null)
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { v.isPressed = true; buzz(); onDown() }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.isPressed = false
                }
                true
            }
        }

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun kw(w: Float) = LinearLayout.LayoutParams(0, dp(46), w).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); setPadding(dp(3), dp(4), dp(3), dp(6)) }
        info = TextView(this).apply { setTextColor(MUTED); textSize = 12f; text = "Hinglish likho ya \uD83C\uDFA4 dabake bolo"; maxLines = 2; setPadding(dp(6), 0, dp(6), 0) }
        sugg = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(info); root.addView(sugg)

        val bar = row()
        bar.addView(key("Samjho", WHITE, ACCENT, 13f) { understand() }.also { it.setTypeface(null, Typeface.BOLD) }, kw(2f))
        bar.addView(key("English", WHITE, ACCENT, 13f) { translate() }.also { it.setTypeface(null, Typeface.BOLD) }, kw(2f))
        bar.addView(key("Reply", WHITE, ACCENT, 13f) { suggest() }.also { it.setTypeface(null, Typeface.BOLD) }, kw(2f))
        val toneBtn = key(tones[0], WHITE, TXT, 13f) {}
        toneBtn.setOnClickListener { toneIdx = (toneIdx + 1) % tones.size; toneBtn.text = tones[toneIdx] }
        bar.addView(toneBtn, kw(2f))
        val mb = key("\uD83C\uDFA4", WHITE, TXT, 18f) { toggleMic() }
        mb.setOnLongClickListener {
            speechLang = if (speechLang == "hi-IN") "en-IN" else "hi-IN"
            say(if (speechLang == "hi-IN") "Mic: Hindi (hi-IN)" else "Mic: English (en-IN)"); true
        }
        micBtn = mb
        bar.addView(mb, kw(1.2f))
        val gb = key("\uD83C\uDF10", WHITE, TXT, 18f) { switchKb() }
        gb.setOnLongClickListener { picker(); true }
        bar.addView(gb, kw(1.2f))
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
        if (::keysBox.isInitialized) { if (mode != 0) { mode = 0; render() }; autoShift() }
    }

    private fun spacer(w: Float) = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, w) }

    private fun keyRow(keys: String, pad: Float = 0f, lead: View? = null, trail: View? = null): LinearLayout {
        val r = row()
        if (pad > 0f) r.addView(spacer(pad))
        lead?.let { r.addView(it, kw(1.5f)) }
        keys.forEach { ch ->
            val b = fkey(ch.toString(), WHITE, TXT, if (ch.isDigit()) 18f else 21f) { type(ch) }
            if (ch.isLetter()) letters.add(b)
            r.addView(b, kw(1f))
        }
        trail?.let { r.addView(it, kw(1.5f)) }
        if (pad > 0f) r.addView(spacer(pad))
        return r
    }

    private fun backKey(): TextView {
        val b = key("\u232B", SPECIAL, TXT, 20f) {}
        val h = Handler(Looper.getMainLooper())
        lateinit var rep: Runnable
        rep = Runnable { del(); h.postDelayed(rep, 50) }
        b.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { v.isPressed = true; buzz(); del(); h.postDelayed(rep, 400) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; h.removeCallbacks(rep) }
            }
            true
        }
        return b
    }

    private fun del() { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL); scheduleAuto() }

    private fun enter() {
        val ei = currentInputEditorInfo
        val a = (ei?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnter = ((ei?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noEnter && a != EditorInfo.IME_ACTION_NONE && a != EditorInfo.IME_ACTION_UNSPECIFIED) currentInputConnection?.performEditorAction(a)
        else currentInputConnection?.commitText("\n", 1)
        afterEnd = false; setShift(true); scheduleAuto()
    }

    private fun bottomRow(first: String, firstMode: Int): LinearLayout {
        val r = row()
        r.addView(fkey(first, SPECIAL, TXT, 15f) { mode = firstMode; render(); scheduleAuto() }, kw(1.5f))
        r.addView(fkey(",", SPECIAL) { commit(",") }, kw(1f))
        r.addView(fkey("\uD83D\uDE0A", WHITE, TXT, 20f) { mode = 2; render() }, kw(1f))
        r.addView(fkey("Hinglish", WHITE, MUTED, 16f) { commit(" ") }, kw(5f))
        r.addView(fkey(".", SPECIAL) { commit(".") }, kw(1f))
        r.addView(fkey("\u21B5", SPECIAL, TXT, 22f) { enter() }, kw(1.5f))
        return r
    }

    private fun render() {
        keysBox.removeAllViews(); letters.clear(); shiftBtn = null; shownShift = false
        when (mode) {
            0 -> {
                keysBox.addView(keyRow("1234567890"))
                keysBox.addView(keyRow("qwertyuiop"))
                keysBox.addView(keyRow("asdfghjkl", 0.5f))
                val sb = fkey("\u21E7", SPECIAL, TXT, 22f) { setShift(!shift) }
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
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                emojis.chunked(8).forEach { line ->
                    val r = row()
                    line.forEach { e -> r.addView(key(e, BG, TXT, 24f) { commit(e) }, kw(1f)) }
                    repeat(8 - line.size) { r.addView(spacer(1f), kw(1f)) }
                    col.addView(r)
                }
                keysBox.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4 * 52)))
                val r = row()
                r.addView(fkey("ABC", SPECIAL, TXT, 15f) { mode = 0; render(); scheduleAuto() }, kw(1.5f))
                r.addView(fkey("Hinglish", WHITE, MUTED, 16f) { commit(" ") }, kw(5f))
                r.addView(backKey(), kw(1.5f))
                keysBox.addView(r)
            }
        }
        refresh()
    }

    private var shownShift = false
    private var afterEnd = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val autoRun = Runnable { autoShift() }

    private fun refresh() {
        if (shownShift != shift) {
            shownShift = shift
            letters.forEach { it.text = if (shift) it.text.toString().uppercase() else it.text.toString().lowercase() }
            shiftBtn?.text = if (shift) "\u2B06" else "\u21E7"
        }
    }

    private fun setShift(v: Boolean) { shift = v; refresh() }

    private fun scheduleAuto() { uiHandler.removeCallbacks(autoRun); uiHandler.postDelayed(autoRun, 250) }

    private fun autoShift() {
        val b = currentInputConnection?.getTextBeforeCursor(3, 0)?.toString() ?: ""
        afterEnd = false
        shift = b.isEmpty() || b.endsWith("\n") || Regex("[.!?]\\s$").containsMatchIn(b)
        if (::keysBox.isInitialized) refresh()
    }

    private fun track(s: String) {
        val last = s.lastOrNull() ?: return
        if (last == '\n' || (last == ' ' && (afterEnd || (s.length > 1 && s[s.length - 2] in ".!?")))) { afterEnd = false; setShift(true) }
        else if (last == '.' || last == '!' || last == '?') { afterEnd = true; setShift(false) }
        else { afterEnd = false; setShift(false) }
    }

    private fun commit(s: String) { currentInputConnection?.commitText(s, 1); track(s) }

    private fun type(c: Char) {
        val s = if (shift && c.isLetter()) c.uppercaseChar().toString() else c.toString()
        currentInputConnection?.commitText(s, 1)
        track(s)
    }

    private fun fieldText(): Pair<String, String> {
        val ic = currentInputConnection ?: return "" to ""
        return (ic.getTextBeforeCursor(3000, 0)?.toString() ?: "") to (ic.getTextAfterCursor(3000, 0)?.toString() ?: "")
    }

    private fun replaceAll(t: String) {
        val ic = currentInputConnection ?: return
        val (b, a) = fieldText()
        ic.beginBatchEdit(); ic.deleteSurroundingText(b.length, a.length); ic.commitText(t, 1); ic.endBatchEdit()
        scheduleAuto()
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
                c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 45000; c.doOutput = true
                c.setRequestProperty("x-goog-api-key", key)
                c.setRequestProperty("content-type", "application/json")
                val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))).put("generationConfig", JSONObject().put("temperature", 0.6))
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val ok = c.responseCode in 200..299
                val s = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
                if (ok) JSONObject(s).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
                else { lastErr = "HTTP ${c.responseCode}"; null }
            } catch (e: Exception) { lastErr = e.javaClass.simpleName; null }
            Handler(Looper.getMainLooper()).post { done(out) }
        }
    }

    private val vib by lazy { getSystemService(Context.VIBRATOR_SERVICE) as Vibrator }

    private fun buzz() {
        try { vib.vibrate(VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (e: Exception) {}
    }

    private fun picker() { (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() }

    private fun switchKb() {
        if (Build.VERSION.SDK_INT >= 28) { if (!switchToNextInputMethod(false)) picker() } else picker()
    }

    private fun mic(on: Boolean) { listening = on; micBtn?.text = if (on) "\u23F9" else "\uD83C\uDFA4" }

    private fun toggleMic() {
        if (listening) { recognizer?.stopListening(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { say("Pehle Quick Reply app me Mic permission do"); return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { say("Is phone me voice recognition nahi mila"); return }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { mic(true); say("Bolo\u2026 (khatam hone par ruk jaayega)") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(e: Int) { mic(false); say("Mic error ($e). Dobara \uD83C\uDFA4 dabao") }
            override fun onPartialResults(b: Bundle?) {
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) say(t)
            }
            override fun onResults(b: Bundle?) {
                mic(false)
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (t.isNullOrBlank()) { say("Kuch sunai nahi diya"); return }
                val before = fieldText().first
                commit((if (before.isNotEmpty() && !before.endsWith(" ") && !before.endsWith("\n")) " " else "") + t + " ")
                say("Likh diya \u2713 Ab English dabao")
            }
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLang)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        r.startListening(i)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        recognizer?.destroy(); recognizer = null; mic(false)
    }

    override fun onDestroy() { recognizer?.destroy(); super.onDestroy() }

    private fun clipText(): String {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val c = cm.primaryClip
        return if (c != null && c.itemCount > 0) c.getItemAt(0).coerceToText(this)?.toString()?.trim() ?: "" else ""
    }

    private fun addCard(t: String) {
        val tv = TextView(this).apply {
            text = t; setTextColor(TXT); textSize = 15f; background = shape(WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        sugg.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
    }

    private fun addReply(rep: String) {
        val rb = key(rep, WHITE, TXT, 15f) { replaceAll(rep); sugg.removeAllViews(); say("Ho gaya \u2713") }
        rb.isSingleLine = false; rb.gravity = Gravity.START or Gravity.CENTER_VERTICAL; rb.setPadding(dp(12), dp(8), dp(12), dp(8))
        sugg.addView(rb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(2), dp(3), dp(2), dp(3)) })
    }

    private val HUMAN = "Sound like a real human typing fast on their phone, NOT like an AI. Use everyday words and contractions (don't, I'm, gonna, wanna). Keep it short, one or two short sentences unless the message really needs more. Casual texting rhythm: starting in lowercase or skipping the final period is fine in a casual tone. Never use em dashes, semicolons, bullet points, headings, quotation marks around the reply, hashtags, or stock phrases like 'Certainly', 'Absolutely', 'I'd be happy to', 'I hope this finds you well', 'Great question', 'Feel free to', 'Sure thing'. Don't over-explain, don't over-apologize, don't use many exclamation marks, and use at most one emoji and only if it truly fits. Don't repeat their words back to them. Mirror their level of formality and message length."

    private fun clean(t: String): String = t.trim().trim('"', '\u201C', '\u201D')
        .replace(" \u2014 ", ", ").replace("\u2014", ", ").replace(" \u2013 ", ", ").replace("\u2013", "-")
        .replace('\u2019', '\'').replace('\u2018', '\'').replace('\u201C', '"').replace('\u201D', '"')
        .replace("\u2026", "...")

    private fun translate() {
        val (b, a) = fieldText()
        val t = (b + a).trim()
        if (t.isEmpty()) { say("Pehle Hinglish likho ya bolo"); return }
        sugg.removeAllViews()
        ask("Translate this chat message (Hindi in Devanagari or Roman letters, Hinglish, or English mix) into natural, fluent English as a real person would text it on WhatsApp, Discord or Instagram. Tone: ${tones[toneIdx]}. Keep the exact meaning and personal voice; do not add or drop anything. $HUMAN Output ONLY the final message, nothing else.\n\nMessage:\n$t") { r ->
            if (r == null) say("Error ($lastErr): key, model ya internet check karo") else { replaceAll(clean(r)); say("Ho gaya \u2713") }
        }
    }

    private fun understand() {
        val msg = clipText()
        if (msg.isEmpty()) { say("Pehle unka message copy karo (long-press \u2192 Copy)"); return }
        sugg.removeAllViews()
        ask("Someone sent me this chat message (may be English, Hindi or Hinglish):\n\"$msg\"\n\nExplain to me in very simple Hinglish (Hindi in Roman letters, easy everyday words) what they are saying and what they want from me, including the tone or any hidden meaning. 2-4 short lines. Do not translate word for word. Output ONLY the explanation.") { r ->
            if (r == null) { say("Error ($lastErr): key, model ya internet check karo"); return@ask }
            say("Message: " + msg.take(60))
            addCard("Matlab:\n$r")
        }
    }

    private fun suggest() {
        val msg = clipText()
        if (msg.isEmpty()) { say("Pehle jo message aaya use copy karo"); return }
        val (b, a) = fieldText()
        val want = (b + a).trim()
        sugg.removeAllViews()
        val mine = if (want.isEmpty()) "(empty, I have not decided what to say)" else want
        ask("You help me reply to a chat message.\n\nTHEIR MESSAGE (any language):\n\"$msg\"\n\nMY OWN WORDS (Hindi, Hinglish or English, may be empty):\n\"$mine\"\n\nRules:\n- Reply only to what they actually said or asked. If they asked a question, answer it.\n- If my words are given, every reply must say exactly that, only polished into natural English. Never add facts, promises or details I did not give.\n- If my words are empty, give 3 genuinely different replies (for example: agree, politely decline or postpone, ask a clarifying question) without inventing personal facts.\n- $HUMAN Tone: ${tones[toneIdx]}.\n- Output format, exactly: first a line starting with MATLAB: that explains in very simple Hinglish what they said and want. Then a line containing only ###. Then the 3 replies separated by lines containing only ---. No labels, no quotes, no other text.") { r ->
            if (r == null) { say("Error ($lastErr): key, model ya internet check karo"); return@ask }
            say("Message: " + msg.take(60))
            val parts = r.split("###", limit = 2)
            val meaning = if (parts.size == 2) parts[0].replace(Regex("^\\s*MATLAB:\\s*", RegexOption.IGNORE_CASE), "").trim() else ""
            val reps = (if (parts.size == 2) parts[1] else r).trim().split(Regex("\\n\\s*---\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }.take(3)
            if (meaning.isNotEmpty()) addCard("Matlab:\n$meaning")
            reps.forEach { addReply(clean(it)) }
        }
    }
}
