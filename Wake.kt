package com.example.mira

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class Wake : Service() {
    companion object {
        var running = false
        var paused = false
    }
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private val loop = Runnable { listen() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("wake", "Wake word", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, "wake").setSmallIcon(R.drawable.logo)
            .setContentTitle("Mira Agent is listening").build()
        val started = runCatching {
            startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.isSuccess
        if (!started) { stopSelf(); return START_NOT_STICKY }
        running = true
        handler.removeCallbacks(loop)
        handler.post(loop)
        return START_NOT_STICKY
    }

    private fun again(delay: Long = 800) {
        handler.removeCallbacks(loop)
        if (running) handler.postDelayed(loop, delay)
    }

    private fun listen() {
        recognizer?.destroy()
        recognizer = null
        if (paused || !SpeechRecognizer.isRecognitionAvailable(this)) return again(1500)
        val prefs = getSharedPreferences("mira", MODE_PRIVATE)
        val name = prefs.getString("name", "Mira")!!
        val names = if (name.equals("Mira", true)) listOf("mira", "মিরা", "मीरा", "meera") else listOf(name)
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) {
                    val heard = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    if (!paused && heard.any { text -> names.any { text.contains(it, true) } }) {
                        // The bound accessibility service is allowed to open Mira from the background
                        Screen.me?.startActivity(Intent(this@Wake, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("listen", true))
                        again(3000)
                    } else again()
                }
                override fun onError(error: Int) { again(1500) }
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
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.getString("lang", "bn-BD"))
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
        }
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(loop)
        recognizer?.destroy()
        super.onDestroy()
    }
}
