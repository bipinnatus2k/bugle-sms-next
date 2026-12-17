package dev.bipinnatus.messaging.arch.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.arch.ValidationApp

/** Handles the "mark read" notification action. */
class MarkReadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MARK_READ) return
        val conversationId = intent.getLongExtra(EXTRA_CONVERSATION_ID, -1L)
        if (conversationId < 0L) return
        val app = context.applicationContext as? ValidationApp ?: return
        val pending = goAsync()
        app.graph.controller.markConversationReadFromNotification(conversationId) { pending.finish() }
    }

    companion object {
        const val ACTION_MARK_READ = "dev.bipinnatus.messaging.arch.ACTION_MARK_READ"
        const val EXTRA_CONVERSATION_ID = "conversationId"
    }
}
