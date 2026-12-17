package dev.bipinnatus.messaging.arch.platform

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.arch.ValidationApp

/** Handles the notification quick-reply RemoteInput action. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REPLY) return
        val conversationId = intent.getLongExtra(EXTRA_CONVERSATION_ID, -1L)
        if (conversationId < 0L) return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val text = results.getCharSequence(KEY_REPLY_TEXT)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val app = context.applicationContext as? ValidationApp ?: return
        val pending = goAsync()
        app.graph.controller.quickReplyFromNotification(conversationId, text) { pending.finish() }
    }

    companion object {
        const val ACTION_REPLY = "dev.bipinnatus.messaging.arch.ACTION_REPLY"
        const val EXTRA_CONVERSATION_ID = "conversationId"
        const val KEY_REPLY_TEXT = "reply_text"
    }
}
