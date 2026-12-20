package com.surya.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.surya.jarvis.accessibility.GestureDispatcher
import com.surya.jarvis.accessibility.ScreenGestureGuard
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Provides narrow, visible-screen automation for MARK.
 *
 * MARK follows an observe -> act -> verify loop. Every actionable element is
 * assigned a ref that belongs to the latest snapshot. Actions against an old
 * snapshot are rejected instead of being guessed against a changed screen.
 */
class JarvisAccessibilityService : AccessibilityService() {

    private data class RefEntry(
        val role: String,
        val label: String,
        val description: String,
        val nativeId: String?
    )

    data class VisualCapture(
        val jpegBase64: String,
        val width: Int,
        val height: Int,
        val token: String
    )

    companion object {
        @Volatile
        private var current: JarvisAccessibilityService? = null
        private const val POST_ACTION_SETTLE_MS = 150L

        fun isEnabled(): Boolean = current != null

        fun inspectScreen(): String = current?.describeVisibleScreen()
            ?: errorMessage("Accessibility control is not enabled. Open Android Accessibility settings and enable MARK.")

        fun captureVisualScreen(): Pair<Boolean, VisualCapture?> = current?.captureScreenWithGrid()
            ?: (false to null)

        fun authorizeConfirmation(action: String, target: String, text: String): String =
            current?.issueConfirmation(action, target, text).orEmpty()

        fun control(
            snapshotId: String,
            ref: String,
            action: String,
            target: String,
            text: String,
            direction: String,
            confirmed: Boolean,
            visualCell: String,
            visualToken: String,
            confirmationToken: String = "",
            x: Int = 0,
            y: Int = 0,
            x2: Int = 0,
            y2: Int = 0,
            degrees: Int = 0,
            durationMs: Long = 300L,
            spreadPx: Int = 0,
            zoom: String = ""
        ): Pair<Boolean, String> = current?.performControl(
            snapshotId,
            ref,
            action,
            target,
            text,
            direction,
            confirmed,
            visualCell,
            visualToken,
            confirmationToken,
            x,
            y,
            x2,
            y2,
            degrees,
            durationMs,
            spreadPx,
            zoom
        ) ?: (false to "Accessibility control is not enabled. Enable MARK in Android Accessibility settings first.")

        private fun errorMessage(message: String): String =
            JSONObject().put("success", false).put("message", message).toString()
    }

    private var snapshotCounter = 0L
    private var currentSnapshotId: String? = null
    private val refs = LinkedHashMap<String, RefEntry>()
    private var snapshotTruncated = false
    private var visualToken: String? = null
    private var visualTokenCreatedAt = 0L
    private var visualWidth = 0
    private var visualHeight = 0
    private var visualGestureConsumed = false
    private val visualGestureAreas = mutableSetOf<String>()
    private var confirmationToken: String? = null
    private var confirmationFingerprint: String? = null
    private var confirmationCreatedAt = 0L

    private val coordinateActions = setOf(
        "tap_at", "long_press_at", "swipe", "pinch", "rotate", "two_finger_swipe"
    )
    private val gestureDispatcher = GestureDispatcher(this)

    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screens are queried only after an explicit MARK tool call. No screen
        // contents are stored or uploaded from accessibility events.
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        gestureDispatcher.shutdown()
        refs.clear()
        currentSnapshotId = null
        visualToken = null
        visualGestureAreas.clear()
        confirmationToken = null
        confirmationFingerprint = null
        if (current === this) current = null
        super.onDestroy()
    }

    private fun performControl(
        snapshotId: String,
        ref: String,
        rawAction: String,
        target: String,
        text: String,
        rawDirection: String,
        confirmed: Boolean,
        visualCell: String,
        suppliedVisualToken: String,
        suppliedConfirmationToken: String,
        x: Int,
        y: Int,
        x2: Int,
        y2: Int,
        degrees: Int,
        durationMs: Long,
        spreadPx: Int,
        zoom: String
    ): Pair<Boolean, String> {
        val outcome = performControlInternal(
            snapshotId, ref, rawAction, target, text, rawDirection, confirmed,
            visualCell, suppliedVisualToken, suppliedConfirmationToken,
            x, y, x2, y2, degrees, durationMs, spreadPx, zoom
        )
        if (!outcome.first) return outcome

        SystemClock.sleep(POST_ACTION_SETTLE_MS)
        val snapshot = runCatching { JSONObject(describeVisibleScreen()) }.getOrNull()
        if (snapshot == null || !snapshot.optBoolean("success", false)) {
            return false to JSONObject()
                .put("success", false)
                .put("status", "verification_failed")
                .put("retryable", true)
                .put("requires_new_snapshot", true)
                .put("action", rawAction.trim().lowercase(Locale.ROOT))
                .put("message", "Action completed, but MARK could not capture a fresh post-action screen snapshot.")
                .toString()
        }

        return true to JSONObject()
            .put("success", true)
            .put("status", "verified")
            .put("verified", true)
            .put("action", rawAction.trim().lowercase(Locale.ROOT))
            .put("message", outcome.second)
            .put("post_action_snapshot", snapshot)
            .toString()
    }

    private fun performControlInternal(
        snapshotId: String,
        ref: String,
        rawAction: String,
        target: String,
        text: String,
        rawDirection: String,
        confirmed: Boolean,
        visualCell: String,
        suppliedVisualToken: String,
        suppliedConfirmationToken: String,
        x: Int,
        y: Int,
        x2: Int,
        y2: Int,
        degrees: Int,
        durationMs: Long,
        spreadPx: Int,
        zoom: String
    ): Pair<Boolean, String> {
        val action = rawAction.trim().lowercase(Locale.ROOT)
        val direction = rawDirection.trim().lowercase(Locale.ROOT)

        if (action.isBlank()) return false to "Specify a visible-screen action."
        if (isSensitive(action, target, text) && !hasValidConfirmation(action, target, text, suppliedConfirmationToken)) {
            return false to "Confirmation is required for this exact action. Ask the user to confirm, then retry with the confirmation token."
        }

        if (action in setOf("back", "home", "overview", "recent_apps")) {
            return when (action) {
                "back" -> globalAction(GLOBAL_ACTION_BACK, "Went back.")
                "home" -> globalAction(GLOBAL_ACTION_HOME, "Went to the Home screen.")
                else -> globalAction(GLOBAL_ACTION_RECENTS, "Opened recent apps.")
            }
        }

        if (action == "visual_tap") {
            if (isSensitive(action, target, text) && !hasValidConfirmation(action, target, text, suppliedConfirmationToken)) {
                return false to "Confirmation is required for this exact visual action."
            }
            return performVisualTap(visualCell, suppliedVisualToken)
        }

        if (action == "press_key" || action == "key") {
            return when (target.lowercase(Locale.ROOT).ifBlank { direction }) {
                "back" -> globalAction(GLOBAL_ACTION_BACK, "Went back.")
                "home" -> globalAction(GLOBAL_ACTION_HOME, "Went to the Home screen.")
                "recents", "recent_apps", "overview" -> globalAction(GLOBAL_ACTION_RECENTS, "Opened recent apps.")
                "notifications" -> globalAction(GLOBAL_ACTION_NOTIFICATIONS, "Opened notifications.")
                "quick_settings" -> globalAction(GLOBAL_ACTION_QUICK_SETTINGS, "Opened quick settings.")
                else -> false to "Unsupported system key. Use back, home, recents, notifications, or quick_settings."
            }
        }

        val expectedSnapshot = currentSnapshotId
        if (expectedSnapshot.isNullOrBlank() || snapshotId.isBlank()) {
            return false to controlError(
                "snapshot_required",
                "No current screen snapshot. Inspect the visible screen before this action."
            )
        }
        if (snapshotId != expectedSnapshot) {
            return false to controlError(
                "stale_reference",
                "The screen changed. Inspect the visible screen again and use a new snapshot and ref."
            )
        }

        if (action in coordinateActions) {
            if (ref.isNotBlank()) return false to controlError(
                "invalid_request",
                "Coordinate actions do not use an element ref.",
                retryable = false,
                requiresNewSnapshot = false
            )
            return executeCoordinateAction(action, x, y, x2, y2, degrees, durationMs, spreadPx, zoom, direction)
        }
        if (ref.isBlank()) {
            return false to controlError(
                "snapshot_required",
                "A snapshot ref is required. Inspect the visible screen and use an exact ref."
            )
        }

        val entry = refs[ref]
            ?: return false to controlError(
                "stale_reference",
                "That ref is not valid for the current snapshot. Inspect the visible screen again."
            )
        val node = resolveRef(entry)
            ?: return false to controlError(
                "stale_reference",
                "That ref is stale or ambiguous on the current screen. Inspect the visible screen again and choose a new ref."
            )
        if (!node.isVisibleToUser && action != "scroll") {
            return false to controlError(
                "stale_reference",
                "That ref is no longer visible. Inspect the visible screen again."
            )
        }
        if (!node.isEnabled) return false to "The selected control is disabled."
        if (action in setOf("tap", "click", "press", "long_press", "swipe_left", "swipe_right", "swipe_up", "swipe_down", "drag", "double_tap", "pinch_in", "pinch_out")) {
            if (validatedGestureBounds(node) == null) {
                return false to "The selected element has empty, tiny, or off-screen bounds. Inspect the screen again and choose a visible target."
            }
        }

        return when (action) {
            "tap", "click", "press" -> tapRef(node, entry.label)
            "type", "input", "write" -> typeIntoRef(node, text, entry.label)
            "scroll" -> scrollRef(node, direction)
            "long_press" -> longPressRef(node, entry.label)
            "swipe_left", "swipe_right", "swipe_up", "swipe_down" -> swipeElement(node, action, entry.label)
            "drag" -> dragElement(node, text.toFloatOrNull() ?: 0f, direction.toFloatOrNull() ?: 0f, entry.label)
            "double_tap" -> doubleTapRef(node, entry.label)
            "pinch_in", "pinch_out" -> pinchZoom(node, action, entry.label)
            else -> false to "Unsupported visible-screen action. Use element actions, coordinate touch, pinch, rotate, two_finger_swipe, press_key, back, home, or overview."
        }
    }

    private fun executeCoordinateAction(
        action: String,
        x: Int,
        y: Int,
        x2: Int,
        y2: Int,
        degrees: Int,
        durationMs: Long,
        spreadPx: Int,
        zoom: String,
        direction: String
    ): Pair<Boolean, String> {
        val edges = screenEdges()
        return when (action) {
            "tap_at" -> dispatchPointGesture(x, y, 80L, "Tapped coordinate ($x, $y).")
            "long_press_at" -> dispatchLongPressGesture(x.toFloat(), y.toFloat(), "Long-pressed coordinate ($x, $y).")
            "swipe" -> {
                val stroke = ScreenGestureGuard.keepOff(ScreenGestureGuard.Stroke(x, y, x2, y2), edges)
                dispatchSwipeGesture(stroke.x1.toFloat(), stroke.y1.toFloat(), stroke.x2.toFloat(), stroke.y2.toFloat(), "Swiped between coordinates.")
            }
            "pinch" -> {
                if (zoom !in setOf("in", "out")) return false to "Pinch zoom must be 'in' or 'out'."
                val strokes = ScreenGestureGuard.pinch(x, y, zoom == "in", edges)
                dispatchTwoStrokeGesture(strokes.first, strokes.second, durationMs, "Pinched ${zoom} at ($x, $y).")
            }
            "rotate" -> {
                val signedDegrees = when (direction) {
                    "counterclockwise", "ccw", "left" -> -kotlin.math.abs(degrees)
                    else -> kotlin.math.abs(degrees)
                }
                val rotation = edges.rotate(x, y, signedDegrees, spreadPx.takeIf { it > 0 })
                    ?: return false to "Rotation does not fit safely on this screen."
                dispatchRotation(rotation, durationMs)
            }
            "two_finger_swipe" -> {
                val swipe = edges.twoFingerSwipe(x, y, x2, y2)
                    ?: return false to "Two-finger swipe does not fit safely on this screen."
                val first = ScreenGestureGuard.Stroke(
                    swipe.x1 - swipe.spacing, swipe.y1, swipe.x2 - swipe.spacing, swipe.y2
                )
                val second = ScreenGestureGuard.Stroke(
                    swipe.x1 + swipe.spacing, swipe.y1, swipe.x2 + swipe.spacing, swipe.y2
                )
                dispatchTwoStrokeGesture(first, second, durationMs, "Performed a two-finger swipe.")
            }
            else -> false to "Unsupported coordinate action."
        }
    }

    private fun screenEdges(): ScreenGestureGuard.Edges {
        val metrics = resources.displayMetrics
        fun dp(value: Int) = (value * metrics.density).toInt()
        return ScreenGestureGuard.Edges(
            metrics.widthPixels,
            metrics.heightPixels,
            side = maxOf(dp(40), dp(24)),
            top = dp(48),
            bottom = dp(56)
        )
    }

    private fun validatedGestureBounds(node: AccessibilityNodeInfo): ScreenGestureGuard.SafeBounds? {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return screenEdges().validateBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
    }

    private fun controlError(
        status: String,
        message: String,
        retryable: Boolean = true,
        requiresNewSnapshot: Boolean = true
    ): String = JSONObject()
        .put("success", false)
        .put("status", status)
        .put("retryable", retryable)
        .put("requires_new_snapshot", requiresNewSnapshot)
        .put("message", message)
        .toString()

    private fun dispatchPointGesture(x: Int, y: Int, duration: Long, description: String): Pair<Boolean, String> {
        val edges = screenEdges()
        val safe = ScreenGestureGuard.keepOff(ScreenGestureGuard.Stroke(x, y, x, y), edges)
        val path = Path().apply { moveTo(safe.x1.toFloat(), safe.y1.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration.coerceIn(1L, 10_000L)))
            .build()
        return dispatchCompletedGesture(gesture, duration, description, "The coordinate gesture did not complete")
    }

    private fun dispatchTwoStrokeGesture(
        first: ScreenGestureGuard.Stroke,
        second: ScreenGestureGuard.Stroke,
        durationMs: Long,
        description: String
    ): Pair<Boolean, String> {
        val duration = durationMs.coerceIn(1L, 10_000L)
        fun path(stroke: ScreenGestureGuard.Stroke) = Path().apply {
            moveTo(stroke.x1.toFloat(), stroke.y1.toFloat())
            lineTo(stroke.x2.toFloat(), stroke.y2.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path(first), 0L, duration))
            .addStroke(GestureDescription.StrokeDescription(path(second), 0L, duration))
            .build()
        return dispatchCompletedGesture(gesture, duration, description, "The multi-touch gesture did not complete")
    }

    private fun dispatchRotation(rotation: ScreenGestureGuard.Rotation, durationMs: Long): Pair<Boolean, String> {
        val oval = RectF(
            (rotation.cx - rotation.radius).toFloat(),
            (rotation.cy - rotation.radius).toFloat(),
            (rotation.cx + rotation.radius).toFloat(),
            (rotation.cy + rotation.radius).toFloat()
        )
        fun arc(start: Float) = Path().apply { addArc(oval, start, rotation.degrees.toFloat()) }
        val duration = durationMs.coerceIn(1L, 10_000L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(arc(180f), 0L, duration))
            .addStroke(GestureDescription.StrokeDescription(arc(0f), 0L, duration))
            .build()
        return dispatchCompletedGesture(
            gesture,
            duration,
            "Rotated the visible surface by ${kotlin.math.abs(rotation.degrees)} degrees.",
            "The rotation gesture did not complete"
        )
    }

    private fun issueConfirmation(action: String, target: String, text: String): String {
        if (!isSensitive(action, target, text)) return ""
        val token = "c" + UUID.randomUUID().toString().replace("-", "")
        confirmationToken = token
        confirmationFingerprint = fingerprint(action, target, text)
        confirmationCreatedAt = System.currentTimeMillis()
        return token
    }

    private fun hasValidConfirmation(action: String, target: String, text: String, supplied: String): Boolean {
        val valid = supplied.isNotBlank() && supplied == confirmationToken &&
            confirmationFingerprint == fingerprint(action, target, text) &&
            System.currentTimeMillis() - confirmationCreatedAt <= 60_000L
        if (valid) {
            confirmationToken = null
            confirmationFingerprint = null
            confirmationCreatedAt = 0L
        }
        return valid
    }

    private fun fingerprint(action: String, target: String, text: String): String =
        listOf(action, target, text).joinToString("\u0000").lowercase(Locale.ROOT)

    private fun performVisualTap(cell: String, suppliedToken: String): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false to "Visual gestures are not supported on this Android version."
        }
        val expectedToken = visualToken
            ?: return false to controlError(
                "stale_visual_token",
                "No fresh visual grounding is available. Call inspect_visual_screen before visual_tap."
            )
        if (suppliedToken.isBlank() || suppliedToken != expectedToken) {
            return false to controlError(
                "stale_visual_token",
                "The visual grounding token is missing or stale. Capture a fresh visual screen before trying again."
            )
        }
        if (System.currentTimeMillis() - visualTokenCreatedAt > 15_000L) {
            visualToken = null
            visualGestureAreas.clear()
            return false to controlError(
                "stale_visual_token",
                "The visual grounding expired. Capture a fresh visual screen before trying again."
            )
        }
        if (visualGestureConsumed) {
            return false to controlError(
                "stale_visual_token",
                "The visual grounding was already used. Inspect the visual screen again before another visual gesture."
            )
        }

        val normalized = cell.trim().uppercase(Locale.ROOT)
        val match = Regex("^([A-H])(1[0-2]|[1-9])$").matchEntire(normalized)
            ?: return false to "Use a visible grid cell such as C7 from the latest visual inspection."
        val column = match.groupValues[1][0] - 'A'
        val row = match.groupValues[2].toInt() - 1
        val area = "${column / 2}:${row / 2}"
        if (!visualGestureAreas.add(area)) {
            return false to "A visual gesture was already attempted in this screen area. Capture a fresh visual screen before retrying."
        }
        if (visualWidth <= 0 || visualHeight <= 0) {
            return false to "The visual screenshot dimensions are unavailable. Capture a fresh visual screen before trying again."
        }

        val x = (column + 0.5f) * visualWidth / 8f
        val y = (row + 0.5f) * visualHeight / 12f
        val path = android.graphics.Path().apply { moveTo(x, y) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 80L))
            .build()
        val result = gestureDispatcher.dispatchBlocking(gesture, 2_000L)
        return if (result.status == GestureDispatcher.Status.COMPLETED) {
            visualGestureConsumed = true
            true to "Requested one visual tap at grid cell $normalized. Inspect the screen again to verify the result."
        } else {
            false to "The visual tap did not complete (${result.status.name.lowercase(Locale.ROOT)}). ${result.message}"
        }
    }

    private fun tapRef(node: AccessibilityNodeInfo, label: String): Pair<Boolean, String> {
        val clickable = if (node.isClickable) node else clickableAncestor(node)
            ?: return false to "The selected element is not clickable. Inspect the screen and choose a clickable control."
        val success = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return if (success) true to "Tapped the visible control '${label.ifBlank { "selected element" }}'."
        else false to "Android rejected the click for the selected control."
    }

    private fun typeIntoRef(node: AccessibilityNodeInfo, text: String, label: String): Pair<Boolean, String> {
        if (text.isBlank()) return false to "Specify the text to enter."
        val editable = if (node.isEditable) node else editableDescendant(node)
            ?: return false to "The selected element is not an editable text field."
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val success = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        return if (success) true to "Entered text into the visible field${label.takeIf { it.isNotBlank() }?.let { " '$it'" } ?: ""}."
        else false to "The visible text field could not accept text."
    }

    private fun scrollRef(node: AccessibilityNodeInfo, direction: String): Pair<Boolean, String> {
        if (!node.isScrollable) return false to "The selected element is not scrollable. Inspect the screen and choose a scrollable area."
        val directional = when (direction) {
            "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT
            "right" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
            else -> null
        }
        val moved = if (directional != null && node.actionList.contains(directional)) {
            node.performAction(directional.id)
        } else {
            val action = when (direction) {
                "up", "backward", "previous" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                "down", "forward", "next", "" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else -> return false to "Use scroll direction up, down, left, or right."
            }
            node.performAction(action)
        }
        return if (moved) true to "Scrolled ${direction.ifBlank { "down" }}."
        else false to "The visible area could not be scrolled."
    }

    private fun longPressRef(node: AccessibilityNodeInfo, label: String): Pair<Boolean, String> {
        val target = if (node.isLongClickable) node else longClickableAncestor(node)
            ?: return false to "Element does not support long press."
        val bounds = validatedGestureBounds(target)
            ?: return false to "The long-press target has invalid screen bounds. Inspect the screen again."
        val point = screenEdges().safePoint(bounds.centerX, bounds.centerY)
            ?: return false to "The long-press target is inside a protected system edge."
        return dispatchLongPressGesture(point.first.toFloat(), point.second.toFloat(), "Long-pressed '$label'.")
    }

    private fun swipeElement(node: AccessibilityNodeInfo, direction: String, label: String): Pair<Boolean, String> {
        val bounds = validatedGestureBounds(node)
            ?: return false to "The swipe target has invalid screen bounds. Inspect the screen again."
        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        when (direction) {
            "swipe_left" -> {
                startX = (bounds.right - 1).toFloat()
                startY = bounds.centerY.toFloat()
                endX = bounds.left.toFloat()
                endY = bounds.centerY.toFloat()
            }
            "swipe_right" -> {
                startX = bounds.left.toFloat()
                startY = bounds.centerY.toFloat()
                endX = (bounds.right - 1).toFloat()
                endY = bounds.centerY.toFloat()
            }
            "swipe_up" -> {
                startX = bounds.centerX.toFloat()
                startY = (bounds.bottom - 1).toFloat()
                endX = bounds.centerX.toFloat()
                endY = bounds.top.toFloat()
            }
            "swipe_down" -> {
                startX = bounds.centerX.toFloat()
                startY = bounds.top.toFloat()
                endX = bounds.centerX.toFloat()
                endY = (bounds.bottom - 1).toFloat()
            }
            else -> return false to "Invalid swipe direction"
        }
        val safe = screenEdges().let {
            ScreenGestureGuard.keepOff(ScreenGestureGuard.Stroke(startX.toInt(), startY.toInt(), endX.toInt(), endY.toInt()), it)
        }
        return dispatchSwipeGesture(safe.x1.toFloat(), safe.y1.toFloat(), safe.x2.toFloat(), safe.y2.toFloat(), "Swiped $direction on '$label'.")
    }

    private fun dragElement(node: AccessibilityNodeInfo, targetX: Float, targetY: Float, label: String): Pair<Boolean, String> {
        val bounds = validatedGestureBounds(node)
            ?: return false to "The drag target has invalid screen bounds. Inspect the screen again."
        val point = screenEdges().safePoint(bounds.centerX, bounds.centerY)
            ?: return false to "The drag target is inside a protected system edge."
        val safe = ScreenGestureGuard.keepOff(
            ScreenGestureGuard.Stroke(point.first, point.second, targetX.toInt(), targetY.toInt()),
            screenEdges()
        )
        return dispatchDragGesture(safe.x1.toFloat(), safe.y1.toFloat(), safe.x2.toFloat(), safe.y2.toFloat(), "Dragged '$label'.")
    }

    private fun doubleTapRef(node: AccessibilityNodeInfo, label: String): Pair<Boolean, String> {
        val clickable = if (node.isClickable) node else clickableAncestor(node)
            ?: return false to "Element not clickable for double tap."
        val bounds = validatedGestureBounds(clickable)
            ?: return false to "The double-tap target has invalid screen bounds. Inspect the screen again."
        val point = screenEdges().safePoint(bounds.centerX, bounds.centerY)
            ?: return false to "The double-tap target is inside a protected system edge."
        return dispatchDoubleTapGesture(point.first.toFloat(), point.second.toFloat(), "Double-tapped '$label'.")
    }

    private fun pinchZoom(node: AccessibilityNodeInfo, action: String, label: String): Pair<Boolean, String> {
        val bounds = validatedGestureBounds(node)
            ?: return false to "The pinch target has invalid screen bounds. Inspect the screen again."
        val point = screenEdges().safePoint(bounds.centerX, bounds.centerY)
            ?: return false to "The pinch target is inside a protected system edge."
        val centerX = point.first.toFloat()
        val centerY = point.second.toFloat()
        val radius = min(bounds.width, bounds.height) / 4f
        return if (action == "pinch_in") {
            dispatchPinchGesture(centerX, centerY, radius, true, "Pinched in on '$label'.")
        } else {
            dispatchPinchGesture(centerX, centerY, radius, false, "Pinched out on '$label'.")
        }
    }

    private fun dispatchSwipeGesture(startX: Float, startY: Float, endX: Float, endY: Float, description: String): Pair<Boolean, String> {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val duration = calculateSwipeDuration(startX, startY, endX, endY)
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchCompletedGesture(gesture, duration, description, "The swipe gesture did not complete")
    }

    private fun dispatchDragGesture(startX: Float, startY: Float, endX: Float, endY: Float, description: String): Pair<Boolean, String> {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo((startX + endX) / 2, (startY + endY) / 2)
            lineTo(endX, endY)
        }
        val duration = calculateDragDuration(startX, startY, endX, endY)
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchCompletedGesture(gesture, duration, description, "The drag gesture did not complete")
    }

    private fun dispatchLongPressGesture(x: Float, y: Float, description: String): Pair<Boolean, String> {
        val path = Path().apply { moveTo(x, y) }
        val duration = ViewConfiguration.getLongPressTimeout().toLong()
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchCompletedGesture(gesture, duration, description, "The long-press gesture did not complete")
    }

    private fun dispatchDoubleTapGesture(x: Float, y: Float, description: String): Pair<Boolean, String> {
        val path = Path().apply { moveTo(x, y) }
        val tapDuration = ViewConfiguration.getTapTimeout().toLong()
        val doubleTapInterval = ViewConfiguration.getDoubleTapTimeout().toLong()
        val stroke1 = GestureDescription.StrokeDescription(path, 0, tapDuration)
        val stroke2 = GestureDescription.StrokeDescription(path, doubleTapInterval, tapDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke1).addStroke(stroke2).build()
        return dispatchCompletedGesture(gesture, doubleTapInterval + tapDuration, description, "The double-tap gesture did not complete")
    }

    private fun dispatchPinchGesture(centerX: Float, centerY: Float, radius: Float, pinchIn: Boolean, description: String): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false to "Multi-touch gestures require Android 7.0+"
        }
        val start1X: Float
        val start1Y: Float
        val end1X: Float
        val end1Y: Float
        val start2X: Float
        val start2Y: Float
        val end2X: Float
        val end2Y: Float
        if (pinchIn) {
            start1X = centerX - radius
            start1Y = centerY
            end1X = centerX - radius / 2
            end1Y = centerY
            start2X = centerX + radius
            start2Y = centerY
            end2X = centerX + radius / 2
            end2Y = centerY
        } else {
            start1X = centerX - radius / 2
            start1Y = centerY
            end1X = centerX - radius
            end1Y = centerY
            start2X = centerX + radius / 2
            start2Y = centerY
            end2X = centerX + radius
            end2Y = centerY
        }
        val edges = screenEdges()
        val first = ScreenGestureGuard.keepOff(
            ScreenGestureGuard.Stroke(start1X.toInt(), start1Y.toInt(), end1X.toInt(), end1Y.toInt()),
            edges
        )
        val second = ScreenGestureGuard.keepOff(
            ScreenGestureGuard.Stroke(start2X.toInt(), start2Y.toInt(), end2X.toInt(), end2Y.toInt()),
            edges
        )
        val path1 = Path().apply { moveTo(first.x1.toFloat(), first.y1.toFloat()); lineTo(first.x2.toFloat(), first.y2.toFloat()) }
        val path2 = Path().apply { moveTo(second.x1.toFloat(), second.y1.toFloat()); lineTo(second.x2.toFloat(), second.y2.toFloat()) }
        // Each finger is an independent stroke starting at the same time.
        // continueStroke() would continue the first pointer rather than create
        // a second simultaneous touch point.
        val stroke1 = GestureDescription.StrokeDescription(path1, 0, 500)
        val stroke2 = GestureDescription.StrokeDescription(path2, 0, 500)
        val gesture = GestureDescription.Builder().addStroke(stroke1).addStroke(stroke2).build()
        return dispatchCompletedGesture(gesture, 500L, description, "The pinch gesture did not complete")
    }

    private fun dispatchCompletedGesture(
        gesture: GestureDescription,
        durationMs: Long,
        successMessage: String,
        failureMessage: String
    ): Pair<Boolean, String> {
        val timeout = (durationMs + 2_000L).coerceIn(1L, 15_000L)
        val result = gestureDispatcher.dispatchBlocking(gesture, timeout)
        return if (result.status == GestureDispatcher.Status.COMPLETED) {
            true to successMessage
        } else {
            false to "$failureMessage (${result.status.name.lowercase(Locale.ROOT)}). ${result.message}"
        }
    }

    private fun calculateSwipeDuration(x1: Float, y1: Float, x2: Float, y2: Float): Long {
        val distance = sqrt((x1 - x2).pow(2) + (y1 - y2).pow(2))
        return (distance / 2f).coerceIn(200f, 800f).toLong()
    }

    private fun calculateDragDuration(x1: Float, y1: Float, x2: Float, y2: Float): Long {
        val distance = sqrt((x1 - x2).pow(2) + (y1 - y2).pow(2))
        return (distance / 1.5f).coerceIn(300f, 1500f).toLong()
    }

    private fun longClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var parent = node.parent
        while (parent != null) {
            if (parent.isLongClickable) return parent
            parent = parent.parent
        }
        return null
    }

    private fun globalAction(action: Int, successMessage: String): Pair<Boolean, String> =
        if (performGlobalAction(action)) true to successMessage
        else false to "Android rejected that navigation action."

    private fun describeVisibleScreen(): String {
        val root = rootInActiveWindow
            ?: return JSONObject().put("success", false).put("message", "No accessible screen is currently visible.").toString()

        visualToken = null
        visualGestureConsumed = false
        visualGestureAreas.clear()

        snapshotCounter += 1
        val snapshotId = "a${snapshotCounter.toString(36)}${UUID.randomUUID().toString().take(6)}"
        val nextRefs = LinkedHashMap<String, RefEntry>()
        val elements = JSONArray()
        snapshotTruncated = false
        collectElements(root, elements, nextRefs, snapshotId, 0)
        refs.clear()
        refs.putAll(nextRefs)
        currentSnapshotId = snapshotId

        return JSONObject()
            .put("success", true)
            .put("snapshot_id", snapshotId)
            .put("package", root.packageName?.toString().orEmpty().ifBlank { "unknown" })
            .put("class", root.className?.toString().orEmpty().ifBlank { "unknown" })
            .put("ref_count", refs.size)
            .put("complete", !snapshotTruncated)
            .put("elements", elements)
            .toString()
    }

    /**
     * Capture one current-screen image for apps whose UI is not exposed through
     * accessibility. The image is deliberately separate from the semantic
     * snapshot and is never captured continuously.
     */
    private fun captureScreenWithGrid(): Pair<Boolean, VisualCapture?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false to null
        }

        val executor = Executors.newSingleThreadExecutor()
        val latch = CountDownLatch(1)
        var result: VisualCapture? = null
        var captureError: String? = null
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val source = screenshot.hardwareBuffer
                            val bitmap = Bitmap.wrapHardwareBuffer(source, screenshot.colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, true)
                            source.close()
                            if (bitmap != null) {
                                drawGroundingGrid(bitmap)
                                val output = ByteArrayOutputStream()
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)
                                val width = bitmap.width
                                val height = bitmap.height
                                val token = "v${UUID.randomUUID().toString().replace("-", "").take(10)}"
                                visualToken = token
                                visualTokenCreatedAt = System.currentTimeMillis()
                                visualWidth = width
                                visualHeight = height
                                visualGestureConsumed = false
                                visualGestureAreas.clear()
                                bitmap.recycle()
                                result = VisualCapture(
                                    Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP),
                                    width,
                                    height,
                                    token
                                )
                            }
                        } catch (_: Exception) {
                            result = null
                        } finally {
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        captureError = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "Internal error during screenshot capture"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "Accessibility access lost. Re-enable MARK in Accessibility settings."
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "Rate limited. Wait 1 second before retrying."
                            ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "Invalid display ID"
                            ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "Invalid window ID"
                            ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "Secure window (banking/auth) - screenshots blocked by system"
                            else -> "Unknown screenshot error: $errorCode"
                        }
                        latch.countDown()
                    }
                }
            )
            latch.await(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            return false to null
        } finally {
            executor.shutdownNow()
        }
        if (captureError != null) {
            return false to null
        }
        return (result != null) to result
    }

    private fun drawGroundingGrid(bitmap: Bitmap) {
        val canvas = Canvas(bitmap)
        val columns = 8
        val rows = 12
        val cellWidth = bitmap.width.toFloat() / columns
        val cellHeight = bitmap.height.toFloat() / rows
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 255, 0, 255)
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (bitmap.width.coerceAtMost(bitmap.height) * 0.028f).coerceAtLeast(18f)
            style = Paint.Style.FILL
            setShadowLayer(4f, 1f, 1f, Color.BLACK)
        }
        for (column in 0..columns) {
            val x = column * cellWidth
            canvas.drawLine(x, 0f, x, bitmap.height.toFloat(), linePaint)
        }
        for (row in 0..rows) {
            val y = row * cellHeight
            canvas.drawLine(0f, y, bitmap.width.toFloat(), y, linePaint)
        }
        for (column in 0 until columns) {
            canvas.drawText(('A'.code + column).toChar().toString(), column * cellWidth + 8f, textPaint.textSize + 8f, textPaint)
        }
        for (row in 0 until rows) {
            canvas.drawText((row + 1).toString(), 8f, row * cellHeight + textPaint.textSize + 8f, textPaint)
        }
    }

    private fun collectElements(
        node: AccessibilityNodeInfo,
        elements: JSONArray,
        outputRefs: MutableMap<String, RefEntry>,
        snapshotId: String,
        depth: Int
    ) {
        if (depth > 20 || elements.length() >= 100) {
            snapshotTruncated = true
            return
        }
        val rawText = node.text?.toString()?.trim().orEmpty()
        val rawDescription = node.contentDescription?.toString()?.trim().orEmpty()
        val role = node.className?.toString()?.substringAfterLast('.') ?: "node"
        val sensitiveNode = node.isPassword || role.contains("password", ignoreCase = true) ||
            rawDescription.contains("otp", ignoreCase = true) || rawDescription.contains("pin", ignoreCase = true)
        val text = if (node.isEditable || sensitiveNode) "" else rawText
        val description = rawDescription.take(160)
        val actionable = node.isClickable || node.isEditable || node.isScrollable || node.actionList.isNotEmpty()
        val visible = node.isVisibleToUser || actionable
        val nativeId = node.viewIdResourceName?.takeIf { it.isNotBlank() }

        if (visible && (text.isNotBlank() || description.isNotBlank() || actionable)) {
            val ref = if (actionable) "@$snapshotId:e${outputRefs.size + 1}" else ""
            val label = text.ifBlank { description }
            val item = JSONObject()
                .put("role", role)
                .put("text", text)
                .put("description", description)
                .put("name", text.ifBlank { description })
                .put("visible", node.isVisibleToUser)
                .put("enabled", node.isEnabled)
                .put("clickable", node.isClickable)
                .put("editable", node.isEditable)
                .put("scrollable", node.isScrollable)
                .put("states", JSONArray().apply {
                    if (node.isEnabled) put("enabled") else put("disabled")
                    if (node.isFocused) put("focused")
                    if (node.isChecked) put("checked")
                    if (node.isSelected) put("selected")
                })
            if (nativeId != null) item.put("native_id", nativeId)
            if (ref.isNotBlank()) {
                item.put("ref", ref)
                item.put("actions", JSONArray().apply {
                    if (node.isClickable) put("click")
                    if (node.isEditable) put("type")
                    if (node.isScrollable) put("scroll")
                })
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                item.put("bounds", JSONObject()
                    .put("left", bounds.left)
                    .put("top", bounds.top)
                    .put("right", bounds.right)
                    .put("bottom", bounds.bottom))
                outputRefs[ref] = RefEntry(role, label, description, nativeId)
            }
            elements.put(item)
        }
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { collectElements(it, elements, outputRefs, snapshotId, depth + 1) }
        }
    }

    /**
     * Re-identify a ref against the current accessibility tree instead of
     * trusting the AccessibilityNodeInfo retained during the old snapshot.
     * Stable identity is role + name/description + optional native view id.
     * Ambiguous matches fail closed so MARK never guesses between controls.
     */
    private fun resolveRef(entry: RefEntry): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val matches = mutableListOf<AccessibilityNodeInfo>()

        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 20 || matches.size > 1) return
            val rawText = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty().take(160)
            val role = node.className?.toString()?.substringAfterLast('.') ?: "node"
            val actionable = node.isClickable || node.isEditable || node.isScrollable || node.actionList.isNotEmpty()
            val visible = node.isVisibleToUser || actionable
            val nativeId = node.viewIdResourceName?.takeIf { it.isNotBlank() }
            val label = if (node.isEditable || node.isPassword) "" else rawText.ifBlank { description }
            val identityMatches = visible && actionable && role == entry.role &&
                label == entry.label && description == entry.description &&
                (entry.nativeId == null || nativeId == entry.nativeId)
            if (identityMatches) matches += node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { walk(it, depth + 1) }
            }
        }

        walk(root, 0)
        return matches.singleOrNull()
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var parent = node.parent
        while (parent != null) {
            if (parent.isClickable) return parent
            parent = parent.parent
        }
        return null
    }

    private fun editableDescendant(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        if (node.isEditable) node
        else (0 until node.childCount).asSequence()
            .mapNotNull { index -> node.getChild(index)?.let(::editableDescendant) }
            .firstOrNull()

    private fun isSensitive(action: String, target: String, text: String): Boolean {
        val value = "$action $target $text".lowercase(Locale.ROOT)
        return listOf(
            "send", "submit", "purchase", "buy", "pay", "delete", "remove",
            "call", "share", "post", "publish", "transfer", "confirm", "install"
        ).any(value::contains)
    }
}
