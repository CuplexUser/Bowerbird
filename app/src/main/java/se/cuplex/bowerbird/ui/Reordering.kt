package se.cuplex.bowerbird.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import se.cuplex.bowerbird.R

/**
 * Lets the user drag the items of a [grid] to another place. The items that can move need a text
 * as their key. [onMove] gets the keys of the dragged item and of the one whose place it takes.
 */
@Stable
internal class Reordering(
    val grid: LazyGridState,
    private val onMove: (from: String, to: String) -> Unit,
) {
    /** The item that follows the finger. */
    var dragged by mutableStateOf<String?>(null)
        private set

    /** Where its top left corner should be. */
    private var place by mutableStateOf(Offset.Zero)

    fun start(key: String) {
        place = find(key)?.offset?.toOffset() ?: return
        dragged = key
    }

    fun dragBy(distance: Offset) {
        place += distance
        moveToPlace()
    }

    fun stop() {
        dragged = null
    }

    /** How far the dragged item is from its place in the grid. */
    fun shift(): Offset {
        val item = dragged?.let(::find) ?: return Offset.Zero
        return place - item.offset.toOffset()
    }

    /** Scrolls while the item is held at the top or bottom edge, by at most [step] pixels. */
    suspend fun scrollAtEdge(step: Float) {
        val item = dragged?.let(::find) ?: return
        val layout = grid.layoutInfo
        val over = place.y + item.size.height - layout.viewportEndOffset
        val under = place.y - layout.viewportStartOffset
        val reach = item.size.height / 2f
        val distance = when {
            over > 0 -> step * (over / reach).coerceAtMost(1f)
            under < 0 -> step * (under / reach).coerceAtLeast(-1f)
            else -> return
        }
        if (grid.scrollBy(distance) != 0f) moveToPlace()
    }

    private fun moveToPlace() {
        val item = dragged?.let(::find) ?: return
        val center = place + Offset(item.size.width / 2f, item.size.height / 2f)
        val target = grid.layoutInfo.visibleItemsInfo.find {
            it.key is String && it.key != item.key &&
                center.x >= it.offset.x && center.x < it.offset.x + it.size.width &&
                center.y >= it.offset.y && center.y < it.offset.y + it.size.height
        } ?: return
        // The grid would otherwise scroll along with its first item.
        if (grid.firstVisibleItemIndex in setOf(item.index, target.index)) {
            grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        }
        onMove(item.key as String, target.key as String)
    }

    private fun find(key: String): LazyGridItemInfo? =
        grid.layoutInfo.visibleItemsInfo.find { it.key == key }
}

/** Keeps the grid scrolling while an item is held at its edge. */
@Composable
internal fun ScrollWhileDragging(reordering: Reordering) {
    val step = with(LocalDensity.current) { 12.dp.toPx() }
    LaunchedEffect(reordering, reordering.dragged != null) {
        while (reordering.dragged != null) {
            withFrameNanos {}
            reordering.scrollAtEdge(step)
        }
    }
}

/** Draws the dragged item where the finger is, on top of the others. */
internal fun Modifier.dragged(
    reordering: Reordering,
    shape: Shape = RectangleShape,
): Modifier = zIndex(1f).graphicsLayer {
    this.shape = shape
    val shift = reordering.shift()
    translationX = shift.x
    translationY = shift.y
    shadowElevation = 8.dp.toPx()
}

/** Lets the user press and hold an item to move it. Goes after what makes the item clickable. */
@Composable
internal fun Modifier.movable(
    key: String,
    reordering: Reordering,
    onStart: () -> Unit,
    onStep: (Int) -> Unit,
    onDropped: () -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val started by rememberUpdatedState(onStart)
    val dropped by rememberUpdatedState(onDropped)
    return semantics {
        customActions = listOf(
            CustomAccessibilityAction("Move back") { onStep(-1); true },
            CustomAccessibilityAction("Move forward") { onStep(1); true },
        )
    }.pointerInput(key, reordering) {
        fun end() {
            reordering.stop()
            dropped()
        }
        detectDragGesturesAfterLongPress(
            onDragStart = {
                started()
                reordering.start(key)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onDragEnd = ::end,
            onDragCancel = ::end,
        ) { change, distance ->
            change.consume()
            reordering.dragBy(distance)
        }
    }
}

/** With a screen reader, [onStep] moves the item by one place instead. */
@Composable
internal fun DragHandle(
    key: String,
    reordering: Reordering,
    onStep: (Int) -> Unit,
    onDropped: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val dropped by rememberUpdatedState(onDropped)
    Box(
        Modifier.size(48.dp)
            .semantics {
                contentDescription = "Drag to move"
                customActions = listOf(
                    CustomAccessibilityAction("Move up") { onStep(-1); true },
                    CustomAccessibilityAction("Move down") { onStep(1); true },
                )
            }
            .pointerInput(key, reordering) {
                fun end() {
                    reordering.stop()
                    dropped()
                }
                detectDragGestures(
                    onDragStart = {
                        reordering.start(key)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = ::end,
                    onDragCancel = ::end,
                ) { change, distance ->
                    change.consume()
                    reordering.dragBy(distance)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_drag), null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
