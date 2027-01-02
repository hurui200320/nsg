package info.skyblond.nsp.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GattOperationQueueTest {

    private data class Op(val id: String, val key: String)

    private fun newQueue(maxRetries: Int = 3) =
        GattOperationQueue<Op, String>(maxRetries = maxRetries, baseRetryDelayMs = 250L) { it.key }

    @Test
    fun dispatchesOperationsSequentiallyByKeyInFifoOrder() {
        val queue = newQueue()
        val op1 = Op("1", "CCCD_PAIR")
        val op2 = Op("2", "CCCD_NOT1")
        val op3 = Op("3", "PAIR_STAGE1")
        queue.enqueue(op1)
        queue.enqueue(op2)
        queue.enqueue(op3)

        assertEquals(op1, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertTrue(queue.hasInFlight)
        assertEquals(op1, queue.inFlight)
        assertEquals(2, queue.pendingSize)
        assertNull(queue.beginNextDispatch())

        assertEquals(
            GattOperationQueue.CallbackResult.Completed(op1),
            queue.onCallbackForKey("CCCD_PAIR")
        )
        assertFalse(queue.hasInFlight)
        assertEquals(op2, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertEquals(
            GattOperationQueue.CallbackResult.Completed(op2),
            queue.onCallbackForKey("CCCD_NOT1")
        )
        assertEquals(op3, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertEquals(
            GattOperationQueue.CallbackResult.Completed(op3),
            queue.onCallbackForKey("PAIR_STAGE1")
        )
        assertNull(queue.beginNextDispatch())
        assertEquals(GattOperationQueue.CallbackResult.Unexpected, queue.onCallbackForKey("PAIR_STAGE1"))
    }

    @Test
    fun retriesRefusedOperationWithBackoffThenExhaustsAndReturnsDropped() {
        val queue = newQueue(maxRetries = 3)
        val op1 = Op("1", "PAIR")
        val op2 = Op("2", "ID")
        val op3 = Op("3", "GEO")
        queue.enqueue(op1)
        queue.enqueue(op2)
        queue.enqueue(op3)

        assertEquals(op1, queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Retry(op1, 1, 250L), queue.onDispatchRefused())
        assertFalse(queue.hasInFlight)

        assertEquals(op1, queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Retry(op1, 2, 500L), queue.onDispatchRefused())

        assertEquals(op1, queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Retry(op1, 3, 750L), queue.onDispatchRefused())

        assertEquals(op1, queue.beginNextDispatch())
        assertEquals(
            GattOperationQueue.RefusalOutcome.Exhausted(op1, listOf(op2, op3)),
            queue.onDispatchRefused()
        )
        assertEquals(0, queue.pendingSize)
        assertNull(queue.inFlight)
        assertNull(queue.beginNextDispatch())
    }

    @Test
    fun lateCallbackAfterTimeoutDoesNotAffectNextOperationWithDifferentKey() {
        val queue = newQueue()
        val geo = Op("geo-1", "GEO")
        val pair = Op("pair-1", "PAIR")
        queue.enqueue(geo)
        queue.enqueue(pair)

        assertEquals(geo, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertTrue(queue.onTimeoutAbandon(geo))
        assertFalse(queue.onTimeoutAbandon(geo))
        assertEquals(1, queue.abandonedCount)

        assertEquals(pair, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertEquals(1, queue.abandonedCount)
        assertEquals(GattOperationQueue.CallbackResult.LateAbandoned, queue.onCallbackForKey("GEO"))
        assertEquals(0, queue.abandonedCount)
        assertEquals(pair, queue.inFlight)

        assertEquals(GattOperationQueue.CallbackResult.Completed(pair), queue.onCallbackForKey("PAIR"))
        assertNull(queue.inFlight)
    }

    @Test
    fun permanentlyLostCallbackDoesNotSwallowNextSameKeyOperation() {
        val queue = newQueue()
        val geo1 = Op("geo-1", "GEO")
        val geo2 = Op("geo-2", "GEO")
        val geo3 = Op("geo-3", "GEO")
        queue.enqueue(geo1)
        queue.enqueue(geo2)
        queue.enqueue(geo3)

        assertEquals(geo1, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertTrue(queue.onTimeoutAbandon(geo1))
        assertEquals(1, queue.abandonedCount)

        // geo1's callback never arrives; once the stack accepts geo2, the stale GEO
        // abandoned marker must be cleared so geo2's real callback completes normally.
        assertEquals(geo2, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertEquals(0, queue.abandonedCount)
        assertEquals(GattOperationQueue.CallbackResult.Completed(geo2), queue.onCallbackForKey("GEO"))

        assertEquals(geo3, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertEquals(GattOperationQueue.CallbackResult.Completed(geo3), queue.onCallbackForKey("GEO"))
        assertNull(queue.inFlight)
    }

    @Test
    fun lateCallbackDuringSameKeyRetryBackoffIsDiscardedBeforeRetrySucceeds() {
        val queue = newQueue()
        val geo1 = Op("geo-1", "GEO")
        val geo2 = Op("geo-2", "GEO")
        queue.enqueue(geo1)
        queue.enqueue(geo2)

        assertEquals(geo1, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertTrue(queue.onTimeoutAbandon(geo1))

        assertEquals(geo2, queue.beginNextDispatch())
        // Stack refuses geo2 (e.g. busy with geo1), so onDispatchAccepted() is not called.
        assertEquals(GattOperationQueue.RefusalOutcome.Retry(geo2, 1, 250L), queue.onDispatchRefused())
        assertEquals(1, queue.abandonedCount)

        assertEquals(GattOperationQueue.CallbackResult.LateAbandoned, queue.onCallbackForKey("GEO"))
        assertEquals(0, queue.abandonedCount)

        assertEquals(geo2, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertEquals(GattOperationQueue.CallbackResult.Completed(geo2), queue.onCallbackForKey("GEO"))
        assertNull(queue.inFlight)
    }

    @Test
    fun abandonedKeysAreBoundedWhenCallbacksNeverArrive() {
        val queue = newQueue()
        repeat(25) { index ->
            val op = Op("op-$index", "KEY_$index")
            queue.enqueue(op)
            assertEquals(op, queue.beginNextDispatch())
            queue.onDispatchAccepted()
            assertTrue(queue.onTimeoutAbandon(op))
        }
        assertEquals(16, queue.abandonedCount)
    }

    @Test
    fun unexpectedCallbackLeavesInFlightOperationIntact() {
        val queue = newQueue()
        val pair = Op("pair-1", "PAIR")
        queue.enqueue(pair)
        assertEquals(pair, queue.beginNextDispatch())
        queue.onDispatchAccepted()

        assertEquals(GattOperationQueue.CallbackResult.Unexpected, queue.onCallbackForKey("GEO"))
        assertEquals(pair, queue.inFlight)
    }

    @Test
    fun clearReturnsInFlightAndDroppedAndClearsAbandonedKeys() {
        val queue = newQueue()
        val geo = Op("geo-1", "GEO")
        val id = Op("id-1", "ID")
        val pair = Op("pair-1", "PAIR")
        queue.enqueue(geo)
        queue.enqueue(id)
        queue.enqueue(pair)

        assertEquals(geo, queue.beginNextDispatch())
        queue.onDispatchAccepted()
        assertTrue(queue.onTimeoutAbandon(geo))
        assertEquals(id, queue.beginNextDispatch())
        queue.onDispatchAccepted()

        val cleared = queue.clear()
        assertEquals(GattOperationQueue.Cleared(inFlight = id, dropped = listOf(pair)), cleared)
        assertFalse(queue.hasInFlight)
        assertEquals(0, queue.pendingSize)
        assertEquals(0, queue.abandonedCount)
        assertNull(queue.beginNextDispatch())
    }
}
