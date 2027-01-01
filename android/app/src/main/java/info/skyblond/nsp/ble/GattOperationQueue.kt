package info.skyblond.nsp.ble

/**
 * Pure Kotlin FIFO queue enforcing a single in-flight GATT operation at a time,
 * with bounded retry backoff when the platform stack refuses a dispatch.
 */
class GattOperationQueue<T>(
    private val maxAttempts: Int = 3,
    private val baseRetryDelayMs: Long = 250L
) {
    private class Entry<T>(val operation: T, var attempts: Int = 0)

    private val pending = ArrayDeque<Entry<T>>()
    private var inFlightEntry: Entry<T>? = null

    val inFlight: T?
        get() = inFlightEntry?.operation

    val pendingSize: Int
        get() = pending.size

    val hasInFlight: Boolean
        get() = inFlightEntry != null

    sealed interface RefusalOutcome<T> {
        data class Retry<T>(
            val operation: T,
            val attempt: Int,
            val delayMs: Long
        ) : RefusalOutcome<T>

        data class Exhausted<T>(val operation: T) : RefusalOutcome<T>
    }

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
        return if (entry.attempts < maxAttempts) {
            entry.attempts++
            pending.addFirst(entry)
            RefusalOutcome.Retry(
                operation = entry.operation,
                attempt = entry.attempts,
                delayMs = baseRetryDelayMs * entry.attempts
            )
        } else {
            pending.clear()
            RefusalOutcome.Exhausted(entry.operation)
        }
    }

    fun onCallbackCompleted(): T? {
        val completed = inFlightEntry?.operation
        inFlightEntry = null
        return completed
    }

    fun clear(): T? {
        pending.clear()
        val cleared = inFlightEntry?.operation
        inFlightEntry = null
        return cleared
    }
}
