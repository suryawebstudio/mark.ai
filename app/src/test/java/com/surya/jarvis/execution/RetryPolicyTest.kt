package com.surya.jarvis.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    private val policy = RetryPolicy()

    @Test
    fun allowsAtMostTwoRetriesForTransientFailures() {
        assertTrue(policy.shouldRetry(ErrorType.STALE_REF, attempt = 0))
        assertTrue(policy.shouldRetry(ErrorType.STALE_REF, attempt = 1))
        assertFalse(policy.shouldRetry(ErrorType.STALE_REF, attempt = 2))
        assertFalse(policy.shouldRetry(ErrorType.STALE_REF, attempt = 3))
    }

    @Test
    fun allowsKnownTransientFailures() {
        assertTrue(policy.shouldRetry(ErrorType.GESTURE_REJECTED, attempt = 0))
        assertTrue(policy.shouldRetry(ErrorType.SCROLL_FAILED, attempt = 0))
        assertTrue(policy.shouldRetry(ErrorType.VERIFICATION_FAILED, attempt = 0))
    }

    @Test
    fun neverAutomaticallyRetriesConsequentialActions() {
        assertFalse(policy.shouldRetry(ErrorType.TIMEOUT, attempt = 0, consequential = true))
        assertFalse(policy.shouldRetry(ErrorType.STALE_REF, attempt = 0, consequential = true))
    }

    @Test
    fun securityAndUnknownFailuresAreNotRetryable() {
        assertFalse(policy.shouldRetry(ErrorType.SECURE_WINDOW, attempt = 0))
        assertFalse(policy.shouldRetry(ErrorType.UNKNOWN, attempt = 0))
    }
}
