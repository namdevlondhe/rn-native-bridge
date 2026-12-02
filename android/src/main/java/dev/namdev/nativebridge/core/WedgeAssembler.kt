package dev.namdev.nativebridge.core

/**
 * Turns key presses from a keyboard-wedge scanner into whole codes. Such a scanner "types" the code, then Enter,
 * a few milliseconds per key. A person is much slower, so a code counts only if every key, Enter included,
 * followed the previous one within [maxKeyIntervalMs].
 *
 * Not thread-safe: key events arrive on the main thread.
 */
class WedgeAssembler(private val maxKeyIntervalMs: Long, private val minLength: Int) {

    sealed interface Result {
        data object Pending : Result
        data class Scanned(val raw: String) : Result
        data class Rejected(val raw: String, val reason: String) : Result
    }

    private val buffer = StringBuilder()
    private var lastKeyMs = 0L
    private var slowestGapMs = 0L

    fun onChar(char: Char, timeMs: Long): Result {
        if (buffer.isNotEmpty()) slowestGapMs = maxOf(slowestGapMs, timeMs - lastKeyMs)
        buffer.append(char)
        lastKeyMs = timeMs
        return Result.Pending
    }

    fun onTerminator(timeMs: Long): Result {
        val raw = buffer.toString()
        val gap = if (raw.isEmpty()) slowestGapMs else maxOf(slowestGapMs, timeMs - lastKeyMs)
        reset()
        return when {
            raw.isEmpty() -> Result.Rejected(raw, "nothing before Enter")
            gap > maxKeyIntervalMs -> Result.Rejected(raw, "typed too slowly for a scanner (${gap} ms gap)")
            raw.length < minLength -> Result.Rejected(raw, "shorter than $minLength characters")
            else -> Result.Scanned(raw)
        }
    }

    fun reset() {
        buffer.clear()
        slowestGapMs = 0
    }
}
