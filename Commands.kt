package com.example.mira

import android.accessibilityservice.AccessibilityService as A
import android.app.AlertDialog
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.EditText
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private var player: MediaPlayer? = null

fun MainActivity.extra(s: String, heard: String): Boolean {
    fun has(vararg w: String) = w.any { s.contains(it) }
    fun after(vararg p: String) = p.firstOrNull { s.startsWith(it) }?.let { heard.trim().substring(it.length) }
    // Leave Mira first, so the command acts on the app underneath
    fun onScreen(action: (Screen) -> Unit) {
        val screen = Screen.me ?: return say(t("অ্যাক্সেসিবিলিটি চালু করুন", "एक्सेसिबिलिटी चालू कीजिए", "Turn on accessibility"))
        moveTaskToBack(true)
        Handler(Looper.getMainLooper()).postDelayed({ action(screen) }, 900)
    }
    val tapWord = after("চাপো ", "दबाओ ", "tap ")
    val typed = after("লিখো ", "लिखो ", "type ")
    val contact = after("call ") ?: listOf(" কে কল করো", " को कॉल करो").firstOrNull { s.endsWith(it) }
        ?.let { heard.trim().dropLast(it.length) }
    val app = after("open ") ?: listOf(" খোলো", " खोलो").firstOrNull { s.endsWith(it) }?.let { heard.trim().dropLast(it.length) }
    after("প্রশ্ন ", "सवाल ", "question ")?.let { q ->
        findAnswer(q)?.let { offerAnswer(it) } ?: say(t("সেভ করা ফাইলে পাইনি", "सेव की हुई फ़ाइलों में नहीं मिला", "Not in your saved files"))
        return true
    }
    when {
        has("স্ক্রিন পড়", "स्क्रीन पढ़", "read screen") -> onScreen { say(it.read().ifBlank { "—" }) }
        tapWord != null -> onScreen { done(it.tap(tapWord)) }
        typed != null -> onScreen { done(it.write(typed)) }
        has("পিছনে", "पीछे", "go back") -> onScreen { it.performGlobalAction(A.GLOBAL_ACTION_BACK) }
        has("হোম", "होम", "go home") -> onScreen { it.performGlobalAction(A.GLOBAL_ACTION_HOME) }
        has("নিচে", "नीचे", "scroll down") -> onScreen { done(it.scroll(true)) }
        has("উপরে", "ऊपर", "scroll up") -> onScreen { done(it.scroll(false)) }
        has("লক", "लॉक", "lock") -> onScreen { it.performGlobalAction(A.GLOBAL_ACTION_LOCK_SCREEN) }
        has("টর্চ", "टॉर्च", "torch") -> done(runCatching {
            val camera = getSystemService(CameraManager::class.java)
            val id = camera.cameraIdList.first { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            camera.setTorchMode(id, !has("বন্ধ", "बंद", "off"))
        }.isSuccess)
        has("ভলিউম", "वॉल्यूम", "आवाज़ कम", "आवाज़ बढ़", "volume") -> {
            val up = has("বাড়া", "बढ़", "up")
            getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC,
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            done(true)
        }
        has("গান থাম", "गाना रोको", "stop song") -> { player?.release(); player = null; done(true) }
        has("গান", "गाना", "play song") -> {
            val uri = getSharedPreferences("mira", 0).getString("song", null)
            player?.release()
            player = uri?.let { MediaPlayer.create(this, Uri.parse(it)) }
            player?.start() ?: done(false)
        }
        contact != null -> callContact(contact.trim())
        app != null -> {
            val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            val found = apps.firstOrNull { it.loadLabel(packageManager).toString().contains(app.trim(), true) }
            val launch = found?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
            if (launch != null) startActivity(launch) else done(false)
        }
        else -> return false
    }
    return true
}

private fun MainActivity.callContact(name: String) {
    val found = linkedMapOf<String, String>()
    runCatching {
        contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER),
            "${Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null)?.use {
            while (it.moveToNext()) found[it.getString(1).filter { c -> c.isDigit() || c == '+' }] = it.getString(0)
        }
    }
    if (found.size != 1) {
        say(if (found.isEmpty()) t("নাম পাইনি", "नाम नहीं मिला", "Name not found")
            else t("একাধিক নম্বর আছে, পুরো নাম বলুন", "एक से ज़्यादा नंबर हैं, पूरा नाम बोलिए", "More than one number, say the full name"))
        return
    }
    val (number, person) = found.entries.first()
    pending = { runCatching { startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))) }.isSuccess }
    say(t("$person এর নম্বর পেয়েছি। কল করব?", "$person का नंबर मिल गया। कॉल करूँ?", "Found $person. Shall I call?"), true)
}

// Only called after the user says yes
fun MainActivity.askGemini(question: String) {
    val key = getSharedPreferences("mira", 0).getString("key", "").orEmpty()
    if (key.isBlank()) return say("Gemini API key?")
    Thread {
        val answer = runCatching {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent")
                .openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.doOutput = true
            c.setRequestProperty("x-goog-api-key", key)
            c.setRequestProperty("Content-Type", "application/json")
            val body = """{"contents":[{"parts":[{"text":${JSONObject.quote("Answer briefly in the language of the question: $question")}}]}]}"""
            c.outputStream.use { it.write(body.toByteArray()) }
            JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        }.getOrElse { t("Gemini এর সাথে যোগাযোগ হলো না", "Gemini से जुड़ नहीं पाई", "Could not reach Gemini") }
        runOnUiThread { say(answer) }
    }.start()
}

fun MainActivity.askKey() {
    val input = EditText(this)
    AlertDialog.Builder(this).setTitle("Gemini API key").setView(input).setPositiveButton("OK") { _, _ ->
        getSharedPreferences("mira", 0).edit().putString("key", input.text.toString().trim()).apply()
    }.show()
}
