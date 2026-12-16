package dev.bipinnatus.messaging.arch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import dev.bipinnatus.messaging.arch.ui.ValidationScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = (application as ValidationApp).graph.controller
        setContent { ValidationScreen(controller) }
    }
}
