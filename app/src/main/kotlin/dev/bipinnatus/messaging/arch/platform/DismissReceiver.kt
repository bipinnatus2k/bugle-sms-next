package dev.bipinnatus.messaging.arch.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.arch.ValidationApp

/** Receives the per-notification deleteIntent (user swiped that one notification away). */
class DismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DISMISS) return
        val conversationId = intent.getLongExtra(EXTRA_CONVERSATION_ID, -1L)
        if (conversationId < 0L) return
        val app = context.applicationContext as? ValidationApp ?: return
        val pending = goAsync()
        app.graph.controller.dismissFromNotification(conversationId) { pending.finish() }
    }

    companion object {
        const val ACTION_DISMISS = "dev.bipinnatus.messaging.arch.ACTION_DISMISS"
        const val EXTRA_CONVERSATION_ID = "conversationId"
    }
}
