package com.surya.jarvis.execution

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollDirectionTest {
    @Test
    fun preservesHorizontalDirections() {
        assertEquals("left", ScrollDirection.normalize("left"))
        assertEquals("right", ScrollDirection.normalize(" RIGHT "))
    }

    @Test
    fun normalizesVerticalAliases() {
        assertEquals("up", ScrollDirection.normalize("backward"))
        assertEquals("up", ScrollDirection.normalize("previous"))
        assertEquals("down", ScrollDirection.normalize("forward"))
        assertEquals("down", ScrollDirection.normalize("next"))
    }

    @Test
    fun blankDirectionDefaultsToDown() {
        assertEquals("down", ScrollDirection.normalize(""))
        assertEquals("down", ScrollDirection.normalize("   "))
    }

    @Test
    fun rejectsUnsupportedDirection() {
        assertNull(ScrollDirection.normalize("diagonal"))
        assertFalse(ScrollDirection.isSupported("diagonal"))
        assertTrue(ScrollDirection.isSupported("left"))
    }
}
