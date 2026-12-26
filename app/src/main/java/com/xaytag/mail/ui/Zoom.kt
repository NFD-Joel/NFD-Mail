package com.xaytag.mail.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Für alles, was groß angezeigt wird, Bild wie Video: zwei Finger oder Doppeltippen vergrößern, nach unten wischen schließt.
 * Waagerechtes Wischen bleibt dem Blättern. [picture] wird vergrößert, [over] liegt fest darüber (etwa der Abspielknopf).
 * Ändert sich [reset], steht das Bild wieder in normaler Größe.
 */
@Composable
fun ZoomBox(close: () -> Unit, modifier: Modifier = Modifier, reset: Any? = null, onTap: () -> Unit = {}, over: @Composable BoxScope.() -> Unit = {}, picture: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap)
    val leave by rememberUpdatedState(close)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var drop by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(reset) { scale = 1f; offset = Offset.Zero }

    fun zoomTo(target: Float, at: Offset, pan: Offset = Offset.Zero) {
        val new = target.coerceIn(1f, 10f)
        val c = at - Offset(size.width / 2f, size.height / 2f)
        val moved = (offset - c) * (new / scale) + c + pan
        val x = size.width * (new - 1) / 2
        val y = size.height * (new - 1) / 2
        scale = new
        offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
    }

    Box(
        modifier.fillMaxSize().onSizeChanged { size = it }
            .pointerInput(Unit) { detectTapGestures(onTap = { tap() }, onDoubleTap = { zoomTo(if (scale > 1.05f) 1f else 2.5f, it) }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val speed = VelocityTracker().apply { addPosition(first.uptimeMillis, first.position) }
                    var way = Offset.Zero
                    var dropping = false
                    // Einmal waagerecht, nach oben oder mit zwei Fingern begonnen: dann schließt diese Bewegung nicht mehr.
                    var decided = scale > 1.01f
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (dropping) {
                            event.changes.firstOrNull { it.id == first.id }?.let { speed.addPosition(it.uptimeMillis, it.position); drop += it.positionChange() }
                            event.changes.forEach { it.consume() }
                        } else if (fingers > 0 && (scale > 1.01f || fingers > 1)) {
                            decided = true
                            val center = event.calculateCentroid(useCurrent = false)
                            if (center != Offset.Unspecified) zoomTo(scale * event.calculateZoom(), center, event.calculatePan())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (!decided) {
                            val c = event.changes.first()
                            speed.addPosition(c.uptimeMillis, c.position)
                            way += c.positionChange()
                            if (c.isConsumed) decided = true
                            else if (way.getDistance() > viewConfiguration.touchSlop) {
                                decided = true
                                dropping = way.y > abs(way.x)
                                // Senkrecht gewischt ist nie ein Tippen.
                                if (abs(way.y) > abs(way.x)) c.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (dropping) {
                        val fast = speed.calculateVelocity().y
                        if (fast > 700.dp.toPx() && drop.y > 0 || drop.y > size.height / 7f && fast > -200.dp.toPx()) leave()
                        // Auch nach dem Schließen: bleibt die Ansicht doch offen, steht das Bild wieder richtig.
                        val from = drop
                        scope.launch { animate(1f, 0f) { v, _ -> drop = from * v } }
                    }
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            // Folgt dem Finger, wird etwas kleiner und verblasst.
            val gone = if (size.height > 0) (drop.y / size.height).coerceIn(0f, 1f) else 0f
            translationX = drop.x
            translationY = drop.y
            scaleX = 1 - gone * 0.4f
            scaleY = scaleX
            alpha = 1 - gone * 0.7f
        }, Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }, Alignment.Center, content = picture)
            over()
        }
    }
}
