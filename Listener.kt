package com.example.mira

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class Msg(val from: String, val text: String, val action: Notification.Action?)

class Listener : NotificationListenerService() {
    companion object {
        var last: Msg? = null
        private val chat = setOf("com.facebook.orca", "com.whatsapp", "com.imo.android.imoim",
            "com.google.android.apps.messaging", "com.samsung.android.messaging")

        fun reply(context: Context, msg: Msg, text: String): Boolean {
            val action = msg.action ?: return false
            val inputs = action.remoteInputs ?: return false
            val intent = Intent()
            val data = Bundle()
            inputs.forEach { data.putCharSequence(it.resultKey, text) }
            RemoteInput.addResultsToIntent(inputs, intent, data)
            return runCatching { action.actionIntent.send(context, 0, intent) }.isSuccess
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val from = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val pkg = sbn.packageName
        if (n.category == Notification.CATEGORY_CALL && n.fullScreenIntent != null &&
            (pkg.contains("dialer") || pkg.contains("incallui") || pkg.contains("telecom"))) {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("caller", from))
        } else if (pkg in chat) {
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            val action = n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
            if (action != null) last = Msg(from, text, action)
        }
    }
}
