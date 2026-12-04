package uk.co.gitwork.foundry.core.model.sync

import kotlin.math.min
import kotlin.random.Random

/**
 * Exponential backoff with "full jitter" (AWS Architecture Blog, 2015): the delay is a
 * uniform random value between 0 and min(cap, base * 2^attempt). Full jitter spreads
 * retries from many devices better than equal or decorrelated jitter.
 */
class Backoff(
    private val baseMs: Long = 2_000,
    private val capMs: Long = 15 * 60_000,
    val maxAttempts: Int = 12,
    private val random: Random = Random.Default,
) {
    init {
        require(baseMs > 0 && capMs >= baseMs && maxAttempts > 0)
    }

    /** Upper bound for [attempt] (0-based), before jitter. */
    fun ceilingMs(attempt: Int): Long {
        require(attempt >= 0)
        // Shift guarded so it can never overflow.
        val exp = if (attempt >= 30) capMs else baseMs shl attempt
        return min(capMs, if (exp <= 0) capMs else exp)
    }

    fun delayMs(attempt: Int): Long = random.nextLong(0, ceilingMs(attempt) + 1)

    fun shouldGiveUp(retryCount: Int): Boolean = retryCount >= maxAttempts
}
