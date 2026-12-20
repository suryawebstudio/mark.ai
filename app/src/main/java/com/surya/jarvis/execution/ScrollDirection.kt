package com.surya.jarvis.execution

/**
 * Converts task-language scroll aliases to the direction understood by the
 * accessibility service while preserving horizontal scrolling.
 */
object ScrollDirection {
    private val supported = setOf("left", "right", "up", "down")

    fun normalize(raw: String): String? = when (raw.trim().lowercase()) {
        "" -> "down"
        "left", "right", "up", "down" -> raw.trim().lowercase()
        "forward", "next" -> "down"
        "backward", "previous" -> "up"
        else -> null
    }

    fun isSupported(raw: String): Boolean = normalize(raw)?.let { it in supported } == true
}
