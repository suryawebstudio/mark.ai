package com.surya.jarvis.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns the lifecycle of one AccessibilityService gesture request.
 *
 * dispatchGesture() returning true means Android accepted the request, not that
 * the gesture finished. Callers must use the callback result and treat only
 * COMPLETED as a successful gesture. The callback receives ACCEPTED once and
 * then exactly one terminal result.
 */
class GestureDispatcher(
    private val service: AccessibilityService,
    private val limits: Limits = Limits()
) {
    data class Limits(
        val defaultTimeoutMs: Long = 5_000L,
        val maximumTimeoutMs: Long = 15_000L
    ) {
        init {
            require(defaultTimeoutMs in 1..maximumTimeoutMs) {
                "defaultTimeoutMs must be positive and no greater than maximumTimeoutMs"
            }
            require(maximumTimeoutMs > 0) { "maximumTimeoutMs must be positive" }
        }
    }

    enum class Status {
        ACCEPTED,
        COMPLETED,
        CANCELLED,
        REJECTED,
        TIMED_OUT,
        FAILED
    }

    data class Result(
        val status: Status,
        val message: String,
        val elapsedMs: Long,
        val isTerminalSuccess: Boolean = status == Status.COMPLETED
    ) {
        val acceptedByAndroid: Boolean
            get() = status != Status.REJECTED && status != Status.FAILED
    }

    private val callbackThread = HandlerThread("MARK-GestureDispatcher").apply { start() }
    private val callbackHandler = Handler(callbackThread.looper)
    private val closed = AtomicBoolean(false)

    fun dispatch(
        gesture: GestureDescription,
        timeoutMs: Long = limits.defaultTimeoutMs,
        callback: (Result) -> Unit
    ) {
        require(timeoutMs in 1..limits.maximumTimeoutMs) {
            "Gesture timeout must be between 1 and ${limits.maximumTimeoutMs}ms"
        }
        if (closed.get()) {
            callback(Result(Status.FAILED, "Gesture dispatcher is shut down.", 0L))
            return
        }

        val startedAt = System.currentTimeMillis()
        val finished = AtomicBoolean(false)
        val timeoutRunnable = Runnable {
            finishOnce(
                finished,
                startedAt,
                Result(Status.TIMED_OUT, "Android did not complete the gesture within ${timeoutMs}ms.", elapsedSince(startedAt)),
                callback
            )
        }
        val gestureCallback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = finishOnce(
                finished,
                startedAt,
                Result(Status.COMPLETED, "Gesture completed.", elapsedSince(startedAt)),
                callback,
                timeoutRunnable
            )

            override fun onCancelled(gestureDescription: GestureDescription?) = finishOnce(
                finished,
                startedAt,
                Result(Status.CANCELLED, "Android cancelled the gesture.", elapsedSince(startedAt)),
                callback,
                timeoutRunnable
            )
        }

        val accepted = try {
            service.dispatchGesture(gesture, gestureCallback, callbackHandler)
        } catch (error: Throwable) {
            finishOnce(
                finished,
                startedAt,
                Result(Status.FAILED, "Gesture dispatch failed: ${error.message ?: error.javaClass.simpleName}", elapsedSince(startedAt)),
                callback,
                timeoutRunnable
            )
            return
        }
        if (!accepted) {
            finishOnce(
                finished,
                startedAt,
                Result(Status.REJECTED, "Android rejected the gesture request.", elapsedSince(startedAt)),
                callback,
                timeoutRunnable
            )
            return
        }

        callback(Result(Status.ACCEPTED, "Android accepted the gesture request.", elapsedSince(startedAt)))
        callbackHandler.postDelayed(timeoutRunnable, timeoutMs)
    }

    /**
     * Synchronous adapter for legacy MARK APIs that return Pair<Boolean,String>.
     * The completion callback runs on this class's dedicated thread, so waiting
     * here cannot deadlock the Android main looper.
     */
    fun dispatchBlocking(
        gesture: GestureDescription,
        timeoutMs: Long = limits.defaultTimeoutMs
    ): Result {
        val terminal = AtomicReference<Result>()
        val latch = CountDownLatch(1)
        dispatch(gesture, timeoutMs) { result ->
            if (result.status != Status.ACCEPTED && terminal.compareAndSet(null, result)) {
                latch.countDown()
            }
        }
        if (terminal.get() == null) {
            try {
                latch.await(timeoutMs + 250L, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        return terminal.get() ?: Result(Status.TIMED_OUT, "Gesture completion wait timed out.", timeoutMs + 250L)
    }

    fun shutdown() {
        if (!closed.compareAndSet(false, true)) return
        callbackHandler.removeCallbacksAndMessages(null)
        callbackThread.quitSafely()
    }

    private fun finishOnce(
        finished: AtomicBoolean,
        startedAt: Long,
        result: Result,
        callback: (Result) -> Unit,
        timeoutRunnable: Runnable? = null
    ) {
        if (!finished.compareAndSet(false, true)) return
        if (timeoutRunnable != null) callbackHandler.removeCallbacks(timeoutRunnable)
        callback(if (result.elapsedMs >= 0L) result else result.copy(elapsedMs = elapsedSince(startedAt)))
    }

    private fun elapsedSince(startedAt: Long): Long =
        (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
}
