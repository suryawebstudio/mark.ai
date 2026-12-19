package com.surya.jarvis.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenGestureGuardTest {
    private val edges = ScreenGestureGuard.Edges(
        width = 1080,
        height = 2400,
        side = 40,
        top = 48,
        bottom = 56
    )

    @Test
    fun swipeStartingAtEdgeIsMovedInsideGestureStrip() {
        val safe = ScreenGestureGuard.keepOff(
            ScreenGestureGuard.Stroke(2, 1200, 700, 1200),
            edges
        )

        assertEquals(40, safe.x1)
        assertEquals(738, safe.x2)
    }

    @Test
    fun pinchKeepsBothFingersInsideDisplay() {
        val (first, second) = ScreenGestureGuard.pinch(20, 1200, zoomIn = true, edges)

        assertTrue(first.x1 >= edges.side)
        assertTrue(second.x1 <= edges.width - 1 - edges.side)
        assertTrue(first.x2 >= edges.side)
        assertTrue(second.x2 <= edges.width - 1 - edges.side)
    }

    @Test
    fun invalidRotationIsRejected() {
        assertNull(edges.rotate(500, 1200, degrees = 0))
        assertNull(edges.rotate(500, 1200, degrees = 181))
    }

    @Test
    fun twoFingerSwipePreservesSpacingAndFitsScreen() {
        val swipe = edges.twoFingerSwipe(100, 1000, 900, 1000)

        assertNotNull(swipe)
        assertEquals(800, swipe!!.x2 - swipe.x1)
        assertTrue(swipe.x1 >= edges.side + swipe.spacing)
        assertTrue(swipe.x2 <= edges.width - 1 - edges.side - swipe.spacing)
    }
}
