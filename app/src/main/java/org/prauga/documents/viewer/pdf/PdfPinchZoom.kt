// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.pdf

import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pinch zooms around the point between the fingers. Once zoomed in, a one-finger drag pans, and any
 * vertical movement past the edge of the zoomed page scrolls the document instead, so reading on
 * while zoomed doesn't stop at the bottom of the screen. Lifting with speed flings. At 1x a
 * one-finger drag is left alone for the list's own scrolling.
 */
internal fun Modifier.pinchZoom(
    zoom: PdfZoomState,
    listState: LazyListState,
    scope: CoroutineScope,
): Modifier =
    pointerInput(Unit) {
        var fling: Job? = null
        val pan = { dx: Float, dy: Float -> zoom.panBy(dx, dy, size, listState) }

        awaitEachGesture {
            fling?.cancel()
            val velocity = VelocityTracker()
            var panning = false
            var dragged = Offset.Zero
            do {
                val event = awaitPointerEvent()
                val multiTouch = event.changes.count { it.pressed } >= 2
                // A page's own long-press selection or a selection handle already took this one.
                val tracked =
                    event.changes.none { it.isConsumed } && (multiTouch || zoom.scale > 1f)
                if (tracked) {
                    val panChange = event.calculatePan()
                    if (!multiTouch && !panning) {
                        // Hold off until the finger has really moved, so a long press still
                        // reaches the page underneath for text selection while zoomed in.
                        dragged += panChange
                        panning = dragged.getDistance() >= viewConfiguration.touchSlop
                    }
                    if (multiTouch || panning) {
                        zoom.applyGesture(event, multiTouch, panChange, size, pan)
                        event.trackAndConsume(velocity, multiTouch)
                    }
                }
            } while (event.changes.any { it.pressed })

            if (panning && zoom.scale > 1f) {
                val v = velocity.calculateVelocity()
                if (abs(v.x) + abs(v.y) > MIN_FLING_VELOCITY) fling = scope.launchFling(v, pan)
            }
        }
    }

/**
 * Pans by [dx], [dy] screen pixels within the zoomed page's bounds; vertical movement past them
 * scrolls the list instead.
 */
private fun PdfZoomState.panBy(dx: Float, dy: Float, size: IntSize, listState: LazyListState) {
    val maxX = size.width * (scale - 1f) / 2f
    val maxY = size.height * (scale - 1f) / 2f
    offsetX = (offsetX + dx).coerceIn(-maxX, maxX)
    val wantedY = offsetY + dy
    offsetY = wantedY.coerceIn(-maxY, maxY)
    val overflow = wantedY - offsetY
    // The list scrolls in its own, unscaled units; on screen they're multiplied by the zoom.
    if (overflow != 0f) listState.dispatchRawDelta(-overflow / scale)
}

private fun PdfZoomState.applyGesture(
    event: PointerEvent,
    multiTouch: Boolean,
    panChange: Offset,
    size: IntSize,
    pan: (Float, Float) -> Unit,
) {
    val zoomChange = if (multiTouch) event.calculateZoom() else 1f
    val oldScale = scale
    val newScale = (oldScale * zoomChange).coerceIn(1f, MAX_ZOOM)
    if (newScale != oldScale) {
        // Keep the content under the fingers' centroid fixed while scaling about the layer's
        // centre (graphicsLayer's default transform origin).
        val centroid = event.calculateCentroid(useCurrent = true)
        val fromCentre = centroid - Offset(size.width / 2f, size.height / 2f)
        val ratio = newScale / oldScale
        offsetX = fromCentre.x - (fromCentre.x - offsetX) * ratio
        offsetY = fromCentre.y - (fromCentre.y - offsetY) * ratio
        scale = newScale
    }
    if (scale <= 1f) {
        offsetX = 0f
        offsetY = 0f
    } else {
        pan(panChange.x, panChange.y)
    }
}

private fun PointerEvent.trackAndConsume(velocity: VelocityTracker, multiTouch: Boolean) {
    changes.firstOrNull { it.pressed }?.let { velocity.addPosition(it.uptimeMillis, it.position) }
    changes.forEach { if (it.positionChange() != Offset.Zero || multiTouch) it.consume() }
}

private fun CoroutineScope.launchFling(velocity: Velocity, pan: (Float, Float) -> Unit): Job =
    launch {
        var lastX = 0f
        var lastY = 0f
        launch {
            animateDecay(0f, velocity.x, FloatExponentialDecaySpec()) { value, _ ->
                pan(value - lastX, 0f)
                lastX = value
            }
        }
        animateDecay(0f, velocity.y, FloatExponentialDecaySpec()) { value, _ ->
            pan(0f, value - lastY)
            lastY = value
        }
    }

private const val MAX_ZOOM = 5f
private const val MIN_FLING_VELOCITY = 300f
