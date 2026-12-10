package moe.shizuku.manager.watchdog

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchdogRecoveryThrottleTest {

    @Test
    fun `first dead check recovers immediately`() {
        val throttle = WatchdogRecoveryThrottle(baseIntervalMs = 180_000L, maxIntervalMs = 900_000L)

        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 1_000L))
    }

    @Test
    fun `does not recover while server is alive or starting`() {
        val throttle = WatchdogRecoveryThrottle(baseIntervalMs = 180_000L, maxIntervalMs = 900_000L)

        assertFalse(throttle.shouldRecover(serverAlive = true, starting = false, nowMs = 1_000L))
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = true, nowMs = 2_000L))
        // After starting finishes, first real recovery attempt should proceed immediately
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 3_000L))
    }

    @Test
    fun `exponential backoff caps at maxIntervalMs`() {
        val throttle = WatchdogRecoveryThrottle(baseIntervalMs = 180_000L, maxIntervalMs = 900_000L)
        var t = 10_000L

        // Attempt 1 (immediate)
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t))

        // Cooldown before attempt 2: 180_000ms
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t + 179_999L))
        t += 180_000L
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t))

        // Cooldown before attempt 3: 360_000ms
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t + 359_999L))
        t += 360_000L
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t))

        // Cooldown before attempt 4: 720_000ms
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t + 719_999L))
        t += 720_000L
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t))

        // Cooldown before attempt 5: capped at 900_000ms (not 1_440_000ms)
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t + 899_999L))
        t += 900_000L
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t))

        // Cooldown before attempt 6: remains capped at 900_000ms
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t + 899_999L))
        t += 900_000L
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = t))
    }

    @Test
    fun `server alive resets backoff and attempt count`() {
        val throttle = WatchdogRecoveryThrottle(baseIntervalMs = 180_000L, maxIntervalMs = 900_000L)

        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 0L))
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 180_000L))
        // Backoff would now be 360_000ms unless reset
        assertFalse(throttle.shouldRecover(serverAlive = true, starting = false, nowMs = 200_000L))

        // Immediate recovery after server comes back and dies again
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 201_000L))
        // Backoff is back to baseIntervalMs (180_000ms)
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 380_999L))
        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 381_000L))
    }

    @Test
    fun `explicit reset clears cooldown immediately`() {
        val throttle = WatchdogRecoveryThrottle(baseIntervalMs = 180_000L, maxIntervalMs = 900_000L)

        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 1_000L))
        assertFalse(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 2_000L))

        throttle.reset()

        assertTrue(throttle.shouldRecover(serverAlive = false, starting = false, nowMs = 2_001L))
    }
}
