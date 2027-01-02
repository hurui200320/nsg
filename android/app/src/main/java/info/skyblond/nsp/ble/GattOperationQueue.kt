package info.skyblond.nsp.ble

/**
 * Pure Kotlin FIFO queue enforcing a single in-flight GATT operation at a time,
 * with callback-identity matching, abandoned-timeout tracking, and bounded retry
 * backoff when the platform stack refuses a dispatch.
 */
class GattOperationQueue<T, K>(
    private val maxRetries: Int = 3,
    private val baseRetryDelayMs: Long = 250L,
    private val keySelector: (T) -> K
) {
    private class Entry<T>(val operation: T, var retries: Int = 0)

    private val pending = ArrayDeque<Entry<T>>()
    private var inFlightEntry: Entry<T>? = null
    private val abandonedKeys = ArrayDeque<K>()

    val inFlight: T?
        get() = inFlightEntry?.operation

    val pendingSize: Int
        get() = pending.size

    val hasInFlight: Boolean
        get() = inFlightEntry != null

    val abandonedCount: Int
        get() = abandonedKeys.size

    sealed interface RefusalOutcome<T> {
        data class Retry<T>(
            val operation: T,
            val retryNumber: Int,
            val delayMs: Long
        ) : RefusalOutcome<T>

        data class Exhausted<T>(
            val operation: T,
            val dropped: List<T>
        ) : RefusalOutcome<T>
    }

    sealed interface CallbackResult<out T> {
        data class Completed<T>(val operation: T) : CallbackResult<T>
        data object LateAbandoned : CallbackResult<Nothing>
        data object Unexpected : CallbackResult<Nothing>
    }

    data class Cleared<T>(
        val inFlight: T?,
        val dropped: List<T>
    )

    fun enqueue(operation: T) {
        pending.addLast(Entry(operation))
    }

    fun beginNextDispatch(): T? {
        if (inFlightEntry != null) return null
        val next = pending.removeFirstOrNull() ?: return null
        inFlightEntry = next
        return next.operation
    }

    fun onDispatchRefused(): RefusalOutcome<T>? {
        val entry = inFlightEntry ?: return null
        inFlightEntry = null
        return if (entry.retries < maxRetries) {
            entry.retries++
            pending.addFirst(entry)
            RefusalOutcome.Retry(
                operation = entry.operation,
                retryNumber = entry.retries,
                delayMs = baseRetryDelayMs * entry.retries
            )
        } else {
            val dropped = pending.map { it.operation }
            pending.clear()
            RefusalOutcome.Exhausted(
                operation = entry.operation,
                dropped = dropped
            )
        }
    }

    fun onDispatchAccepted() {
        val entry = inFlightEntry ?: return
        val key = keySelector(entry.operation)
        // Once the stack accepts a new op with this key, any earlier timed-out op with
        // the same key is no longer occupying the stack; clear stale markers so the new
        // op's real callback is never swallowed.
        abandonedKeys.removeAll { it == key }
    }

    fun onTimeoutAbandon(expected: T): Boolean {
        if (inFlightEntry?.operation !== expected) return false
        inFlightEntry = null
        while (abandonedKeys.size >= MAX_ABANDONED_KEYS) {
            abandonedKeys.removeFirst()
        }
        abandonedKeys.addLast(keySelector(expected))
        return true
    }

    fun onCallbackForKey(key: K): CallbackResult<T> {
        if (abandonedKeys.remove(key)) {
            return CallbackResult.LateAbandoned
        }
        val entry = inFlightEntry
        if (entry != null && keySelector(entry.operation) == key) {
            inFlightEntry = null
            return CallbackResult.Completed(entry.operation)
        }
        return CallbackResult.Unexpected
    }

    fun clear(): Cleared<T> {
        val previousInFlight = inFlightEntry?.operation
        val dropped = pending.map { it.operation }
        pending.clear()
        abandonedKeys.clear()
        inFlightEntry = null
        return Cleared(inFlight = previousInFlight, dropped = dropped)
    }

    private companion object {
        const val MAX_ABANDONED_KEYS = 16
    }
}
