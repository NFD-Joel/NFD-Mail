package com.xaytag.mail.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Schlüssel des Eintrags unter dem Finger. */
fun LazyListState.keyAt(at: Offset): Any? {
    val y = at.y + layoutInfo.viewportStartOffset
    return layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.key
}

/** true, wenn der Finger lange genug still lag. */
private suspend fun AwaitPointerEventScope.heldStill(down: PointerInputChange): Boolean =
    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            val moved = changes.any { !it.pressed || (it.position - down.position).getDistance() > viewConfiguration.touchSlop }
            if (changes.size > 1 || moved) break
        }
    } == null

/**
 * Halten wählt aus, danach ziehen wählt alles dazwischen aus. Zurückziehen nimmt es wieder weg.
 * Beginnt man auf einem schon gewählten Eintrag, wird umgekehrt abgewählt. Am Rand scrollt die Liste weiter.
 */
@Composable
fun <K : Any> Modifier.dragSelect(
    list: ScrollableState, order: List<K>, selected: Set<K>, hit: (Offset) -> K?, onChange: (Set<K>) -> Unit,
): Modifier {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val keys by rememberUpdatedState(order)
    val before by rememberUpdatedState(selected)
    val find by rememberUpdatedState(hit)
    val change by rememberUpdatedState(onChange)
    return pointerInput(list) {
        val edge = 72.dp.toPx()
        val fastest = 18.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!heldStill(down)) return@awaitEachGesture
            val start = find(down.position) ?: return@awaitEachGesture
            val all = keys
            val place = HashMap<K, Int>(all.size * 2).also { m -> all.forEachIndexed { i, k -> m[k] = i } }
            val from = place[start] ?: return@awaitEachGesture
            val base = before
            val adding = start !in base
            var last: Int? = null
            fun reach(key: K?) {
                val to = place[key ?: return] ?: return
                if (to == last) return
                last = to
                val range = all.subList(minOf(from, to), maxOf(from, to) + 1)
                change(if (adding) LinkedHashSet(base).apply { addAll(range) } else base - range.toSet())
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            reach(start)
            var at = down.position
            var speed = 0f
            val scrolling = scope.launch {
                while (isActive) {
                    withFrameNanos {}
                    if (speed != 0f && list.scrollBy(speed) != 0f) reach(find(at))
                }
            }
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Alles verbrauchen, damit weder gescrollt noch am Ende angetippt wird.
                    event.changes.forEach { it.consume() }
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    if (finger == null || !finger.pressed) break
                    at = finger.position
                    speed = when {
                        at.y < edge -> -fastest * ((edge - at.y) / edge).coerceAtMost(1f)
                        at.y > size.height - edge -> fastest * ((at.y - size.height + edge) / edge).coerceAtMost(1f)
                        else -> 0f
                    }
                    reach(find(at))
                }
            } finally {
                scrolling.cancel()
            }
        }
    }
}
