package com.surya.jarvis.accessibility

import kotlin.math.abs

/**
 * Keeps injected touches out of Android's system gesture strips and fits
 * multi-touch gestures inside the visible display. This is deliberately a
 * pure planner so the safety rules can be tested without a physical phone.
 */
object ScreenGestureGuard {
    data class Stroke(val x1: Int, val y1: Int, val x2: Int, val y2: Int)
    data class Rotation(val cx: Int, val cy: Int, val radius: Int, val degrees: Int)
    data class TwoFingerSwipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val spacing: Int)

    class Edges(
        val width: Int,
        val height: Int,
        val side: Int,
        val top: Int,
        val bottom: Int
    ) {
        private val right get() = width - 1 - side
        private val lastY get() = height - 1 - bottom
        private val shortSide get() = minOf(width, height)
        private fun onScreen(x: Int, y: Int) = x in 0 until width && y in 0 until height

        fun rotate(x: Int, y: Int, degrees: Int, spreadPx: Int? = null): Rotation? {
            if (!onScreen(x, y) || degrees == 0 || degrees !in -180..180 || (spreadPx != null && spreadPx <= 0)) return null
            val maxRadius = maxOf(1, shortSide / 6)
            val requested = spreadPx?.let { (it / 2).coerceIn(1, maxRadius) } ?: maxRadius
            val minRadius = minOf(requested, maxOf(1, shortSide / 20))
            if (right - side < 2 * minRadius || lastY - top < 2 * minRadius) return null
            val cx = x.coerceIn(side + minRadius, right - minRadius)
            val cy = y.coerceIn(top + minRadius, lastY - minRadius)
            val radius = minOf(requested, cx - side, right - cx, cy - top, lastY - cy)
            return Rotation(cx, cy, radius, degrees)
        }

        fun twoFingerSwipe(x1: Int, y1: Int, x2: Int, y2: Int): TwoFingerSwipe? {
            if (!onScreen(x1, y1) || !onScreen(x2, y2) || (x1 == x2 && y1 == y2)) return null
            val dx = x2 - x1
            val dy = y2 - y1
            val spacing = maxOf(1, shortSide / 20)
            val left = side + spacing
            val lastX = right - spacing
            if (abs(dx) > lastX - left || abs(dy) > lastY - top) return null
            val sx = x1.coerceIn(left - minOf(0, dx), lastX - maxOf(0, dx))
            val sy = y1.coerceIn(top - minOf(0, dy), lastY - maxOf(0, dy))
            return TwoFingerSwipe(sx, sy, sx + dx, sy + dy, spacing)
        }
    }

    fun keepOff(stroke: Stroke, edges: Edges): Stroke {
        val x1 = stroke.x1.coerceIn(edges.side, maxOf(edges.side, edges.width - 1 - edges.side))
        val y1 = stroke.y1.coerceIn(edges.top, maxOf(edges.top, edges.height - 1 - edges.bottom))
        val dx = x1 - stroke.x1
        val dy = y1 - stroke.y1
        return Stroke(
            x1,
            y1,
            (stroke.x2 + dx).coerceIn(0, maxOf(0, edges.width - 1)),
            (stroke.y2 + dy).coerceIn(0, maxOf(0, edges.height - 1))
        )
    }

    fun pinch(
        x: Int,
        y: Int,
        zoomIn: Boolean,
        edges: Edges
    ): Pair<Stroke, Stroke> {
        val far = minOf((edges.width * 0.30f).toInt(), maxOf(0, (edges.width - 1 - 2 * edges.side) / 2))
        val near = minOf((edges.width * 0.05f).toInt(), far)
        val cx = x.coerceIn(
            edges.side + far,
            maxOf(edges.side + far, edges.width - 1 - edges.side - far)
        )
        val cy = y.coerceIn(edges.top, maxOf(edges.top, edges.height - 1 - edges.bottom))
        val (from, to) = if (zoomIn) near to far else far to near
        return Stroke(cx - from, cy, cx - to, cy) to Stroke(cx + from, cy, cx + to, cy)
    }
}
