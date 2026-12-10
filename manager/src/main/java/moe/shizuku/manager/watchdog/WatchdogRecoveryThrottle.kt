package moe.shizuku.manager.watchdog

internal class WatchdogRecoveryThrottle(
    private val baseIntervalMs: Long = 180_000L,
    private val maxIntervalMs: Long = 900_000L
) {

    private var lastAttemptMs: Long? = null
    private var consecutiveAttempts = 0

    @Synchronized
    fun shouldRecover(serverAlive: Boolean, starting: Boolean, nowMs: Long): Boolean {
        if (serverAlive) {
            lastAttemptMs = null
            consecutiveAttempts = 0
            return false
        }
        if (starting) {
            return false
        }
        val previousAttemptMs = lastAttemptMs
        if (previousAttemptMs != null) {
            val cooldownMs = cooldownForAttempt(consecutiveAttempts - 1)
            if (nowMs - previousAttemptMs < cooldownMs) {
                return false
            }
        }
        lastAttemptMs = nowMs
        consecutiveAttempts += 1
        return true
    }

    @Synchronized
    fun reset() {
        lastAttemptMs = null
        consecutiveAttempts = 0
    }

    private fun cooldownForAttempt(attemptIndex: Int): Long {
        var cooldown = baseIntervalMs.coerceAtLeast(0L)
        val cap = maxIntervalMs.coerceAtLeast(0L)
        if (cooldown >= cap) {
            return cap
        }
        repeat(attemptIndex.coerceAtLeast(0)) {
            if (cooldown >= cap) {
                return cap
            }
            cooldown = if (cooldown > cap / 2) cap else cooldown * 2
        }
        return cooldown.coerceAtMost(cap)
    }
}
