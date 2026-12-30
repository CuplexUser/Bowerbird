package se.cuplex.bowerbird.ui

import android.app.Activity
import android.provider.Settings.System
import android.view.WindowManager.LayoutParams
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.pow
import se.cuplex.bowerbird.R

/**
 * How bright the screen is while the app has it. The phone's own setting stays as it is.
 *
 * Levels go from 0 to 1 in steps that look equally large. Android's own numbers don't: half of the
 * light looks like much more than half as bright.
 */
internal class Brightness(private val activity: Activity?) {
    /** Null while the user isn't changing it. */
    var level by mutableStateOf<Float?>(null)
        private set

    fun start() {
        val window = activity?.window ?: return
        val now = window.attributes.screenBrightness.takeIf { it >= 0 }
            ?: (System.getInt(activity.contentResolver, System.SCREEN_BRIGHTNESS, 128) / 255f)
        level = levelOf(now)
    }

    fun change(by: Float) {
        val new = ((level ?: return) + by).coerceIn(LOWEST, 1f)
        level = new
        set(lightOf(new))
    }

    fun stop() {
        level = null
    }

    /** Goes back to what the phone is set to. */
    fun reset() {
        level = null
        set(LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
    }

    private fun set(brightness: Float) {
        val window = activity?.window ?: return
        window.attributes = window.attributes.apply { screenBrightness = brightness }
    }

    companion object {
        /** Lower than this, the picture is hard to find back. */
        const val LOWEST = 0.1f
        private const val CURVE = 2.2f

        fun levelOf(light: Float) = light.coerceIn(0f, 1f).pow(1 / CURVE).coerceIn(LOWEST, 1f)
        fun lightOf(level: Float) = level.pow(CURVE)
    }
}

/** What was chosen counts until [isOn] ends, so it never outlasts the fullscreen video. */
@Composable
internal fun rememberBrightness(isOn: Boolean): Brightness {
    val activity = LocalActivity.current
    val brightness = remember(activity) { Brightness(activity) }
    DisposableEffect(brightness, isOn) {
        onDispose { if (isOn) brightness.reset() }
    }
    return brightness
}

/**
 * Changes the brightness when a finger first rests on the left side of the picture and then moves
 * up or down. Without the rest, every swipe that leaves fullscreen could change it by accident.
 * This looks at touches before [pinch], [dragDown] and the video view, and only takes them after
 * the rest. The edges at the top and the bottom are left out, because the buttons are there.
 *
 * [onTooSoon] hears of a finger that moves up or down without the rest, to explain how it works.
 */
internal fun Modifier.slideForBrightness(
    brightness: Brightness,
    onStart: () -> Unit,
    onTooSoon: (up: Boolean) -> Unit,
): Modifier = pointerInput(brightness) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!isForBrightness(down.position, size)) return@awaitEachGesture
        fun PointerEvent.finger() = changes.singleOrNull()?.takeIf { it.id == down.id && it.pressed }
        // Null when the finger rested. Zero when it was a tap or another finger joined.
        val moved = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var way: Offset
            do {
                val finger = awaitPointerEvent(PointerEventPass.Initial).finger()
                    ?: return@withTimeoutOrNull Offset.Zero
                way = finger.position - down.position
            } while (way.getDistance() < viewConfiguration.touchSlop)
            way
        }
        if (moved != null) {
            if (abs(moved.y) > abs(moved.x)) onTooSoon(moved.y < 0)
            return@awaitEachGesture
        }
        brightness.start()
        onStart()
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                val finger = event.finger() ?: break
                val up = finger.previousPosition.y - finger.position.y
                // Two thirds of the height is all the way from dark to bright.
                brightness.change(up / (size.height * 2 / 3f))
            }
        } finally {
            brightness.stop()
        }
    }
}

internal fun isForBrightness(at: Offset, size: IntSize) =
    at.x < size.width / 3f && at.y > size.height * 0.2f && at.y < size.height * 0.75f

@Composable
internal fun BrightnessBar(level: Float, modifier: Modifier) = BrightnessPill(modifier) {
    LinearProgressIndicator(
        { (level - Brightness.LOWEST) / (1 - Brightness.LOWEST) }, Modifier.width(160.dp),
        color = Color.White, trackColor = Color(0x55FFFFFF), drawStopIndicator = {},
    )
}

@Composable
internal fun BrightnessHint(modifier: Modifier) = BrightnessPill(modifier) {
    Text(
        "For brightness, hold still first, then slide", color = Color.White,
        style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun BrightnessPill(modifier: Modifier, content: @Composable () -> Unit) = Row(
    modifier.clip(CircleShape).background(Color(0xCC0B0E22))
        .padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_brightness), "Brightness", Modifier.size(20.dp), Color.White)
    content()
}
