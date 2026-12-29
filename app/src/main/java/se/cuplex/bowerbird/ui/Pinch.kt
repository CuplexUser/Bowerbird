package se.cuplex.bowerbird.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Reports when two fingers move apart (true) or together (false), once they moved far enough to
 * mean it. Like [dragDown], it looks at touches before the video view does. From the second finger
 * on, that view gets nothing, so its buttons don't show up.
 */
internal fun Modifier.pinch(onPinch: (apart: Boolean) -> Unit): Modifier = pointerInput(onPinch) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinching = false
        var zoom = 1f
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } > 1) pinching = true
            if (pinching) {
                zoom *= event.calculateZoom()
                if (zoom > 1.12f || zoom < 0.89f) {
                    onPinch(zoom > 1f)
                    zoom = 1f
                }
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}
