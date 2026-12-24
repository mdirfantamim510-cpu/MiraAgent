package com.example.mira

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.view.Gravity
import android.widget.*
import java.util.Locale

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("mira", MODE_PRIVATE) }
    private lateinit var tts: TextToSpeech
    private var ready = false
    private var recognizer: SpeechRecognizer? = null
    private lateinit var status: TextView
    var pending: (() -> Boolean)? = null
    private var fromWake = false
    private var afterSpeech: (() -> Unit)? = null
    private val langs = arrayOf("bn-BD", "hi-IN", "en-US")

    private val lang get() = prefs.getString("lang", "bn-BD")!!
    private val agent get() = prefs.getString("name", "Mira")!!
    fun t(bn: String, hi: String, en: String) =
        when (lang.take(2)) { "bn" -> bn; "hi" -> hi; else -> en }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        draw()
        tts = TextToSpeech(this) {
            ready = it == TextToSpeech.SUCCESS
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) {
                    runOnUiThread {
                        val next = afterSpeech
                        afterSpeech = null
                        if (next != null) next()
                        else if (id == "ask") listen()
                        else if (fromWake) { fromWake = false; moveTaskToBack(true) }
                    }
                }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) {}
            })
            handle(intent)
        }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, "android.permission.POST_NOTIFICATIONS"), 1)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }

    private fun handle(i: Intent) {
        if (i.getBooleanExtra("listen", false)) { i.removeExtra("listen"); fromWake = true; Wake.paused = true; pending = null; window.decorView.postDelayed({ listen() }, 500); return }
        val caller = i.getStringExtra("caller") ?: return
        i.removeExtra("caller")
        pending = null
        say(t("$caller কল করছে। ধরুন বা কাটুন বলুন।", "$caller का कॉल है। उठाओ या काटो बोलिए।",
            "$caller is calling. Say answer or reject."), true)
    }

    fun say(text: String, thenListen: Boolean = false) {
        status.text = text
        afterSpeech = null
        if (!ready) return
        recognizer?.destroy()
        recognizer = null
        tts.language = Locale.forLanguageTag(lang)
        tts.setPitch(if (prefs.getBoolean("male", false)) 0.75f else 1.15f)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, if (thenListen) "ask" else "say")
    }

    fun speakThen(text: String, action: () -> Unit) {
        Wake.paused = true
        say(text)
        afterSpeech = action
    }

    // Every phone command, and every yes, passes the voice check first
    private fun listen() {
        if (voiceLocked()) verifyVoice { startListen() } else startListen()
    }

    private fun startListen() {
        tts.stop()
        recognizer?.destroy()
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Speech recognition not available"; return }
        status.text = t("শুনছি…", "सुन रही हूँ…", "Listening…")
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) {
                    command(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
                }
                override fun onError(error: Int) {
                    pending = null
                    say(t("শুনতে পাইনি", "सुन नहीं पाई", "I did not catch that"))
                }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(type: Int, b: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
        }
    }

    fun done(ok: Boolean) =
        say(if (ok) t("হয়ে গেছে", "हो गया", "Done") else t("করা গেল না", "नहीं हो सका", "It did not work"))

    private fun command(heard: String) {
        val s = heard.lowercase().trim()
        fun has(vararg w: String) = w.any { s.contains(it) }
        val waiting = pending
        if (waiting != null) {
            pending = null
            status.text = ""
            // Only a whole-word yes sends; anything else cancels
            val yes = s in setOf("হ্যাঁ", "হ্যা", "পাঠাও", "हाँ", "हां", "भेजो", "yes", "send")
            if (yes) { if (!waiting()) done(false) else if (status.text.isEmpty()) done(true) } else say(t("বাতিল", "रद्द किया", "Cancelled"))
            return
        }
        if (extra(s, heard)) return
        val phone = getSystemService(TelecomManager::class.java)
        val prefix = listOf("জবাব ", "উত্তর ", "जवाब ", "reply ").firstOrNull { s.startsWith(it) }
        val msg = Listener.last
        when {
            prefix != null -> if (msg == null) say(t("কোনো মেসেজ নেই", "कोई मैसेज नहीं है", "No message")) else {
                val body = heard.trim().substring(prefix.length)
                pending = { Listener.reply(this, msg, body) }
                say(t("${msg.from} কে পাঠাব: $body?", "${msg.from} को भेजूँ: $body?", "Send to ${msg.from}: $body?"), true)
            }
            has("পড়", "पढ़", "read") -> say(msg?.let { "${it.from}: ${it.text}" }
                ?: t("কোনো মেসেজ নেই", "कोई मैसेज नहीं है", "No message"))
            has("কাটো", "কেটে", "काटो", "reject") -> done(runCatching { @Suppress("DEPRECATION") phone.endCall() }.getOrDefault(false))
            has("ধরো", "ধরুন", "রিসিভ", "उठाओ", "answer", "receive") ->
                done(runCatching { @Suppress("DEPRECATION") phone.acceptRingingCall() }.isSuccess)
            else -> findAnswer(heard)?.let { offerAnswer(it) } ?: run {
                pending = { status.text = "…"; askGemini(heard); true }
                say(t("বুঝিনি। Gemini কে জিজ্ঞেস করব?", "समझ नहीं आया। Gemini से पूछूँ?", "Not understood. Ask Gemini?"), true)
            }
        }
    }

    private fun box(color: String, radius: Float) =
        GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = radius }

    private fun draw() {
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((24 * dp).toInt(), (48 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt())
        }
        root.addView(TextView(this).apply { text = "$agent Agent"; textSize = 30f; setTextColor(Color.WHITE) })
        root.addView(ImageButton(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = null
            contentDescription = t("বলতে চাপুন", "बोलने के लिए दबाएँ", "Tap to speak")
            setOnClickListener { pending = null; listen() }
        }, LinearLayout.LayoutParams((200 * dp).toInt(), (200 * dp).toInt()).apply { topMargin = (40 * dp).toInt() })
        status = TextView(this).apply {
            text = t("লোগো চেপে বলুন", "लोगो दबाकर बोलिए", "Tap the logo and speak")
            textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#5EEAD4"))
        }
        root.addView(status, LinearLayout.LayoutParams(-1, 0, 1f))
        fun row(label: String, click: () -> Unit) = root.addView(Button(this).apply {
            text = label; isAllCaps = false; textSize = 17f; setTextColor(Color.WHITE)
            background = box("#2C2266", 18 * dp); setOnClickListener { click() }
        }, LinearLayout.LayoutParams(-1, (56 * dp).toInt()).apply { topMargin = (10 * dp).toInt() })
        row(t("ভাষা", "भाषा", "Language")) {
            pick(arrayOf("বাংলা", "हिन्दी", "English")) { prefs.edit().putString("lang", langs[it]).apply(); draw() }
        }
        row(t("কণ্ঠ", "आवाज़", "Voice")) {
            pick(arrayOf(t("মেয়ে", "लड़की", "Female"), t("ছেলে", "लड़का", "Male"))) {
                prefs.edit().putBoolean("male", it == 1).apply()
            }
        }
        row(t("নাম", "नाम", "Name")) {
            val input = EditText(this).apply { setText(agent) }
            AlertDialog.Builder(this).setView(input).setPositiveButton("OK") { _, _ ->
                prefs.edit().putString("name", input.text.toString().ifBlank { "Mira" }).apply(); draw()
            }.show()
        }
        row(t("মেসেজের অনুমতি", "मैसेज की अनुमति", "Message access")) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        row(t("স্ক্রিন ও ভাসমান লোগোর অনুমতি", "स्क्रीन और floating logo की अनुमति", "Screen and floating logo access")) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        row(t("ভাসমান লোগো চালু/বন্ধ", "Floating logo चालू/बंद", "Floating logo on/off")) {
            prefs.edit().putBoolean("bubble", !prefs.getBoolean("bubble", true)).apply()
            Screen.me?.showBubble()
        }
        row(t("গান বাছুন", "गाना चुनें", "Choose song")) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), 2)
        }
        row("Gemini") { askKey() }
        row(t("নাম ডেকে জাগানো চালু/বন্ধ", "नाम से जगाना चालू/बंद", "Wake word on/off")) { toggleWake() }
        row(t("কণ্ঠ সেভ / মুছুন", "आवाज़ सेव / हटाएँ", "Save / remove voice")) { voiceSetup() }
        row(t("কণ্ঠ যাচাই চালু/বন্ধ", "आवाज़ की जाँच चालू/बंद", "Voice check on/off")) { voiceSwitch() }
        row(t("আমার ফাইল", "मेरी फ़ाइलें", "My files")) { projects() }
        root.setBackgroundColor(Color.parseColor("#1B1446"))
        setContentView(ScrollView(this).apply { isFillViewport = true; addView(root) })
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (request == 3) return importNote(uri)
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.edit().putString("song", uri.toString()).apply()
    }

    private fun toggleWake() {
        if (Wake.running) {
            Wake.running = false
            stopService(Intent(this, Wake::class.java))
            say(t("বন্ধ", "बंद", "Off"))
        } else if (Screen.me == null || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != 0) {
            say(t("আগে মাইক ও অ্যাক্সেসিবিলিটি অনুমতি দিন", "पहले माइक और एक्सेसिबिलिटी की अनुमति दें", "Allow microphone and accessibility first"))
        } else {
            startForegroundService(Intent(this, Wake::class.java))
            say(t("চালু। আমার নাম বলুন।", "चालू। मेरा नाम बोलिए।", "On. Say my name."))
        }
    }

    override fun onResume() { super.onResume(); Wake.paused = true }

    private fun pick(items: Array<String>, chosen: (Int) -> Unit) {
        AlertDialog.Builder(this).setItems(items) { _, i -> chosen(i) }.show()
    }

    override fun onStop() { afterSpeech = null; Wake.paused = false; fromWake = false; recognizer?.destroy(); recognizer = null; pending = null; super.onStop() }
    override fun onDestroy() { tts.shutdown(); super.onDestroy() }
}
