package dev.bipinnatus.messaging.arch.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.arch.ValidationApp

/** Receives the notification deleteIntent (user swiped the notification away). */
class DismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DISMISS) return
        val conversationId = intent.getLongExtra(EXTRA_CONVERSATION_ID, ALL_CONVERSATIONS)
        val app = context.applicationContext as? ValidationApp ?: return
        val pending = goAsync()
        if (conversationId == ALL_CONVERSATIONS) {
            app.graph.controller.dismissAllFromNotification { pending.finish() }
        } else if (conversationId >= 0L) {
            app.graph.controller.dismissFromNotification(conversationId) { pending.finish() }
        } else {
            pending.finish()
        }
    }

    companion object {
        const val ACTION_DISMISS = "dev.bipinnatus.messaging.arch.ACTION_DISMISS"
        const val EXTRA_CONVERSATION_ID = "conversationId"
        const val ALL_CONVERSATIONS = -1L
    }
}
