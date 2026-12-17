package dev.bipinnatus.messaging.arch

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.bipinnatus.messaging.arch.ui.ValidationScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = (application as ValidationApp).graph.controller
        controller.handleNotificationIntent(intent)
        setContent { ValidationScreen(controller) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        (application as ValidationApp).graph.controller.handleNotificationIntent(intent)
    }

    companion object {
        const val ACTION_OPEN_CONVERSATION = "dev.bipinnatus.messaging.arch.ACTION_OPEN_CONVERSATION"
        const val EXTRA_CONVERSATION_ID = "conversationId"
    }
}
