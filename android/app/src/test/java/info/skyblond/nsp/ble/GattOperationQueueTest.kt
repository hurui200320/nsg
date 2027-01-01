package info.skyblond.nsp.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GattOperationQueueTest {

    @Test
    fun dispatchesOperationsSequentiallyInFifoOrder() {
        val queue = GattOperationQueue<String>(maxAttempts = 3, baseRetryDelayMs = 250L)
        queue.enqueue("CCCD_PAIR")
        queue.enqueue("CCCD_NOT1")
        queue.enqueue("PAIR_STAGE1")

        assertEquals("CCCD_PAIR", queue.beginNextDispatch())
        assertTrue(queue.hasInFlight)
        assertEquals("CCCD_PAIR", queue.inFlight)
        assertEquals(2, queue.pendingSize)
        assertNull(queue.beginNextDispatch())

        assertEquals("CCCD_PAIR", queue.onCallbackCompleted())
        assertFalse(queue.hasInFlight)
        assertEquals("CCCD_NOT1", queue.beginNextDispatch())
        assertEquals("CCCD_NOT1", queue.onCallbackCompleted())
        assertEquals("PAIR_STAGE1", queue.beginNextDispatch())
        assertEquals("PAIR_STAGE1", queue.onCallbackCompleted())
        assertNull(queue.beginNextDispatch())
        assertNull(queue.onCallbackCompleted())
    }

    @Test
    fun retriesRefusedOperationAtFrontWithBackoffThenExhaustsAndClearsQueue() {
        val queue = GattOperationQueue<String>(maxAttempts = 3, baseRetryDelayMs = 250L)
        queue.enqueue("OP_1")
        queue.enqueue("OP_2")

        assertEquals("OP_1", queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Retry("OP_1", 1, 250L), queue.onDispatchRefused())
        assertFalse(queue.hasInFlight)

        assertEquals("OP_1", queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Retry("OP_1", 2, 500L), queue.onDispatchRefused())

        assertEquals("OP_1", queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Retry("OP_1", 3, 750L), queue.onDispatchRefused())

        assertEquals("OP_1", queue.beginNextDispatch())
        assertEquals(GattOperationQueue.RefusalOutcome.Exhausted("OP_1"), queue.onDispatchRefused())
        assertEquals(0, queue.pendingSize)
        assertNull(queue.inFlight)
        assertNull(queue.beginNextDispatch())
    }

    @Test
    fun clearResetsInFlightAndPendingItems() {
        val queue = GattOperationQueue<String>()
        queue.enqueue("OP_1")
        queue.enqueue("OP_2")
        assertEquals("OP_1", queue.beginNextDispatch())

        assertEquals("OP_1", queue.clear())
        assertFalse(queue.hasInFlight)
        assertEquals(0, queue.pendingSize)
        assertNull(queue.beginNextDispatch())
    }
}
