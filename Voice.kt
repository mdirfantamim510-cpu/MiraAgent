package com.example.mira

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.text.InputType
import android.widget.EditText
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlin.math.sqrt

// Offline speaker check. The voice print never leaves the phone.
private var extractor: SpeakerEmbeddingExtractor? = null
private const val THRESHOLD = 0.5f

private fun MainActivity.store() = getSharedPreferences("voice", 0)
private fun MainActivity.enrolled() = store().contains("print")
fun MainActivity.voiceLocked() = enrolled() && store().getBoolean("on", true)

// Turning the check off needs the PIN, so that another person cannot switch it off
fun MainActivity.voiceSwitch() {
    if (!enrolled()) return voiceSetup()
    if (!voiceLocked()) {
        store().edit().putBoolean("on", true).apply()
        return say(t("কণ্ঠ যাচাই চালু", "आवाज़ की जाँच चालू", "Voice check on"))
    }
    val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
    AlertDialog.Builder(this).setTitle("PIN").setView(input).setPositiveButton("OK") { _, _ ->
        if (input.text.toString() == store().getString("pin", "")) {
            store().edit().putBoolean("on", false).apply()
            say(t("কণ্ঠ যাচাই বন্ধ", "आवाज़ की जाँच बंद", "Voice check off"))
        } else say("PIN ✗")
    }.show()
}

@SuppressLint("MissingPermission")
private fun MainActivity.sample(): FloatArray {
    val rate = 16000
    val pcm = ShortArray(rate * 4)
    val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, pcm.size * 2)
    try {
        recorder.startRecording()
        var n = 0
        while (n < pcm.size) {
            val r = recorder.read(pcm, n, pcm.size - n)
            check(r > 0)
            n += r
        }
    } finally {
        recorder.release()
    }
    val samples = FloatArray(pcm.size) { pcm[it] / 32768f }
    // Silence or near silence is not a voice sample
    check(sqrt(samples.map { it * it }.average()) > 0.01)
    val e = extractor ?: SpeakerEmbeddingExtractor(assets,
        SpeakerEmbeddingExtractorConfig(model = "speaker.onnx", numThreads = 2)).also { extractor = it }
    val stream = e.createStream()
    stream.acceptWaveform(samples, rate)
    stream.inputFinished()
    val result = e.compute(stream)
    stream.release()
    return result
}

private fun cosine(a: FloatArray, b: FloatArray): Float {
    var dot = 0f
    var x = 0f
    var y = 0f
    for (i in a.indices) { dot += a[i] * b[i]; x += a[i] * a[i]; y += b[i] * b[i] }
    return dot / (sqrt(x) * sqrt(y) + 1e-9f)
}

private fun MainActivity.record(prompt: String, done: (FloatArray?) -> Unit) = speakThen(prompt) {
    Thread {
        val result = runCatching { sample() }.getOrNull()
        runOnUiThread { if (!isDestroyed) done(result) }
    }.start()
}

fun MainActivity.verifyVoice(pass: () -> Unit) {
    val saved = store().getString("print", "")!!.split(",").map { it.toFloat() }.toFloatArray()
    record(t("বলুন: এটা আমার ফোন", "बोलिए: यह मेरा फ़ोन है", "Say: this is my phone")) {
        if (it != null && it.size == saved.size && cosine(it, saved) >= THRESHOLD) pass()
        else { pending = null; say(t("কণ্ঠ মেলেনি", "आवाज़ मेल नहीं खाई", "Voice did not match")) }
    }
}

private fun MainActivity.enroll(pin: String, samples: List<FloatArray>) {
    if (samples.size == 3) {
        val mean = FloatArray(samples[0].size) { i -> samples.sumOf { it[i].toDouble() }.toFloat() / 3 }
        store().edit().putString("print", mean.joinToString(",")).putString("pin", pin).apply()
        say(t("আপনার কণ্ঠ সেভ হয়েছে", "आपकी आवाज़ सेव हो गई", "Your voice is saved"))
        return
    }
    record(t("নমুনা ${samples.size + 1}: এখন চার সেকেন্ড কথা বলুন",
        "नमूना ${samples.size + 1}: अब चार सेकंड बोलिए", "Sample ${samples.size + 1}: speak for four seconds")) {
        if (it == null) say(t("শোনা গেল না, আবার চেষ্টা করুন", "सुनाई नहीं दिया, फिर कोशिश करें", "Could not hear you, try again"))
        else enroll(pin, samples + it)
    }
}

// New lock: choose a PIN, then 3 samples. Existing lock: the PIN removes it.
fun MainActivity.voiceSetup() {
    val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
    AlertDialog.Builder(this)
        .setTitle(if (enrolled()) t("লক সরাতে PIN দিন", "लॉक हटाने के लिए PIN", "PIN to remove lock")
            else t("নতুন PIN (৪+ সংখ্যা)", "नया PIN (4+ अंक)", "New PIN (4+ digits)"))
        .setView(input)
        .setPositiveButton("OK") { _, _ ->
            val pin = input.text.toString()
            if (enrolled()) {
                if (pin == store().getString("pin", "")) { store().edit().clear().apply(); say("OK") } else say("PIN ✗")
            } else if (pin.length >= 4) enroll(pin, emptyList()) else say("PIN ✗")
        }.show()
}
