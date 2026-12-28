package com.example.mira.phone

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

data class Message(
    val app: String, val sender: String, val text: String, val time: Long, val key: String,
    val reply: PendingIntent?, val remoteInput: RemoteInput?
)

/** Keeps recent Messenger, WhatsApp and imo messages in memory only. */
object Messages {
    val apps = mapOf(
        "com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp Business", "com.facebook.orca" to "Messenger",
        "com.facebook.mlite" to "Messenger", "com.imo.android.imoim" to "imo"
    )
    private val list = ArrayList<Message>()

    @Synchronized fun add(m: Message) {
        list.removeAll { it.key == m.key && it.text == m.text }
        list.add(m)
        while (list.size > 30) list.removeAt(0)
    }

    @Synchronized fun recent() = list.toList()

    /** Latest replyable message, optionally from a named sender. */
    @Synchronized fun target(name: String): Message? = list.lastOrNull {
        it.reply != null && (name.isBlank() || it.sender.contains(name.trim(), true))
    }

    fun send(context: Context, m: Message, text: String): Boolean {
        val input = m.remoteInput ?: return false
        val intent = Intent()
        RemoteInput.addResultsToIntent(arrayOf(input), intent, Bundle().apply { putCharSequence(input.resultKey, text) })
        return runCatching { m.reply!!.send(context, 0, intent) }.isSuccess
    }
}

class MiraNotificationService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn?.notification ?: return
        val app = Messages.apps[sbn.packageName] ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val sender = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
        var intent: PendingIntent? = null
        var input: RemoteInput? = null
        for (action in n.actions.orEmpty()) {
            val free = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: continue
            intent = action.actionIntent; input = free; break
        }
        Messages.add(Message(app, sender, text.take(500), sbn.postTime, sbn.key, intent, input))
    }
}
