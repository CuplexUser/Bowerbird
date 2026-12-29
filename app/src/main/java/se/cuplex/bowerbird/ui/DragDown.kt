package se.cuplex.bowerbird.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

/**
 * Reports downward drags that start in the top [area] pixels. It looks at touches before the
 * video view does, because that view would otherwise claim them all. Taps and sideways drags,
 * such as on the seek bar, still reach the view. A second finger ends the drag, because that is a
 * [pinch].
 */
internal fun Modifier.dragDown(
    key: Any?,
    area: () -> Float,
    onDrag: (distance: Float) -> Unit,
    onEnd: (distance: Float, velocity: Float) -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.y > area()) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        val tracker = VelocityTracker()
        var moved = Offset.Zero
        var dragging = false
        while (true) {
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            if (changes.count { it.pressed } > 1) {
                if (dragging) onEnd(0f, 0f)
                return@awaitEachGesture
            }
            val change = changes.firstOrNull { it.id == down.id } ?: break
            moved += change.positionChange()
            tracker.addPosition(change.uptimeMillis, change.position)
            if (!dragging) {
                if (abs(moved.x) > slop || moved.y < -slop) return@awaitEachGesture
                dragging = moved.y > slop
            }
            if (dragging) {
                change.consume()
                onDrag((moved.y - slop).coerceAtLeast(0f))
            }
            if (!change.pressed) break
        }
        if (dragging) onEnd((moved.y - slop).coerceAtLeast(0f), tracker.calculateVelocity().y)
    }
}
