package com.surya.jarvis.accessibility

import kotlin.math.abs

/**
 * Keeps injected touches out of Android's system gesture strips and fits
 * gestures inside the visible display. This is deliberately a pure planner so
 * the safety rules can be tested without a physical phone.
 */
object ScreenGestureGuard {
    data class Stroke(val x1: Int, val y1: Int, val x2: Int, val y2: Int)
    data class SafeBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val centerX: Int get() = left + width / 2
        val centerY: Int get() = top + height / 2
    }
    data class Rotation(val cx: Int, val cy: Int, val radius: Int, val degrees: Int)
    data class TwoFingerSwipe(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val spacing: Int)

    class Edges(
        val width: Int,
        val height: Int,
        val side: Int,
        val top: Int,
        val bottom: Int
    ) {
        init {
            require(width > 0 && height > 0) { "display dimensions must be positive" }
            require(side >= 0 && top >= 0 && bottom >= 0) { "gesture edge margins cannot be negative" }
        }

        private val right get() = width - 1 - side
        private val lastY get() = height - 1 - bottom
        private val shortSide get() = minOf(width, height)
        private fun onScreen(x: Int, y: Int) = x in 0 until width && y in 0 until height

        /**
         * Clamps a non-empty accessibility region to the active display. A
         * region that is empty, fully outside, or too small for a stable touch
         * target is rejected instead of being guessed.
         */
        fun validateBounds(left: Int, top: Int, right: Int, bottom: Int, minimumSize: Int = 2): SafeBounds? {
            if (right <= left || bottom <= top || minimumSize < 1) return null
            val safeLeft = left.coerceIn(0, width - 1)
            val safeTop = top.coerceIn(0, height - 1)
            val safeRight = right.coerceIn(1, width)
            val safeBottom = bottom.coerceIn(1, height)
            if (safeRight <= safeLeft || safeBottom <= safeTop) return null
            if (safeRight - safeLeft < minimumSize || safeBottom - safeTop < minimumSize) return null
            return SafeBounds(safeLeft, safeTop, safeRight, safeBottom)
        }

        /** Returns a point constrained away from system gesture strips. */
        fun safePoint(x: Int, y: Int): Pair<Int, Int>? {
            if (right < side || lastY < top) return null
            return x.coerceIn(side, right) to y.coerceIn(top, lastY)
        }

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
        val start = edges.safePoint(stroke.x1, stroke.y1) ?: return stroke
        val end = edges.safePoint(stroke.x2, stroke.y2) ?: return stroke
        return Stroke(start.first, start.second, end.first, end.second)
    }

    fun pinch(x: Int, y: Int, zoomIn: Boolean, edges: Edges): Pair<Stroke, Stroke> {
        val far = minOf((edges.width * 0.30f).toInt(), maxOf(0, (edges.width - 1 - 2 * edges.side) / 2))
        val near = minOf((edges.width * 0.05f).toInt(), far)
        val cx = x.coerceIn(edges.side + far, maxOf(edges.side + far, edges.width - 1 - edges.side - far))
        val cy = y.coerceIn(edges.top, maxOf(edges.top, edges.height - 1 - edges.bottom))
        val (from, to) = if (zoomIn) near to far else far to near
        return Stroke(cx - from, cy, cx - to, cy) to Stroke(cx + from, cy, cx + to, cy)
    }
}
