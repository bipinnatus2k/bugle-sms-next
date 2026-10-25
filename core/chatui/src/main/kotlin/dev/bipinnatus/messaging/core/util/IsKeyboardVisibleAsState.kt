package dev.bipinnatus.messaging.core.util

import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

private const val KeyboardVisibilityThreshold = 0.15

@Composable
fun isKeyboardVisibleAsState(): State<Boolean> {
    val view = LocalView.current
    val state = remember { mutableStateOf(false) }
    DisposableEffect(view) {
        val rect = Rect()
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            view.getWindowVisibleDisplayFrame(rect)
            val screenHeight = view.rootView.height
            val visibleDelta = screenHeight - rect.bottom
            state.value = visibleDelta > screenHeight * KeyboardVisibilityThreshold
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose {
            view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
    }
    return state
}

