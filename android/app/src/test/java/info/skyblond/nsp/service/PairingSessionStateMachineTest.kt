package info.skyblond.nsp.service

import info.skyblond.nsp.ble.protocol.SnapBridgeIdSolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingSessionStateMachineTest {

    private val firstCandidate = SnapBridgeIdSolver.Candidate(1_000L, "0102030405060708")
    private val secondCandidate = SnapBridgeIdSolver.Candidate(2_000L, "1112131415161718")

    @Test
    fun autoExtractLifecycleRestoresNonNullOriginalIdWhenExhausted() {
        val tracker = AutoExtractTracker()
        tracker.beginScan()
        assertTrue(tracker.isActive)

        tracker.beginCandidates("AABBCCDD", listOf(firstCandidate, secondCandidate))
        assertTrue(tracker.isActive)
        assertEquals(AutoExtractTracker.NextCandidateResult.Test(firstCandidate), tracker.nextCandidate())
        assertEquals(AutoExtractTracker.NextCandidateResult.Test(secondCandidate), tracker.nextCandidate())

        val exhausted = tracker.nextCandidate()
        assertEquals(
            AutoExtractTracker.NextCandidateResult.Exhausted(
                AutoExtractTracker.RestoreFixedId("AABBCCDD")
            ),
            exhausted
        )
        assertFalse(tracker.isActive)
        assertNull(tracker.cancelAndConsumeRestore())
    }

    @Test
    fun autoExtractLifecycleRestoresNullOriginalIdWhenExhausted() {
        val tracker = AutoExtractTracker()
        tracker.beginCandidates(null, listOf(firstCandidate))
        assertEquals(AutoExtractTracker.NextCandidateResult.Test(firstCandidate), tracker.nextCandidate())
        assertEquals(
            AutoExtractTracker.NextCandidateResult.Exhausted(
                AutoExtractTracker.RestoreFixedId(null)
            ),
            tracker.nextCandidate()
        )
        assertFalse(tracker.isActive)
    }

    @Test
    fun cancelDuringScanDoesNotRestoreOrOverwriteExistingFixedId() {
        val tracker = AutoExtractTracker()
        tracker.beginScan()
        assertTrue(tracker.isActive)
        assertNull(tracker.cancelAndConsumeRestore())
        assertFalse(tracker.isActive)
    }

    @Test
    fun cancelMidExtractionRestoresOriginalIdOnce() {
        val tracker = AutoExtractTracker()
        tracker.beginCandidates("DEADBEEF", listOf(firstCandidate, secondCandidate))
        assertEquals(AutoExtractTracker.NextCandidateResult.Test(firstCandidate), tracker.nextCandidate())

        assertEquals(AutoExtractTracker.RestoreFixedId("DEADBEEF"), tracker.cancelAndConsumeRestore())
        assertFalse(tracker.isActive)
        assertNull(tracker.cancelAndConsumeRestore())
    }

    @Test
    fun stage2AcceptedClearsQueueAndSkipsRollback() {
        val tracker = AutoExtractTracker()
        tracker.beginCandidates("DEADBEEF", listOf(firstCandidate, secondCandidate))
        assertEquals(AutoExtractTracker.NextCandidateResult.Test(firstCandidate), tracker.nextCandidate())

        assertTrue(tracker.onStage2Accepted())
        assertFalse(tracker.isActive)
        assertFalse(tracker.onStage2Accepted())
        assertNull(tracker.cancelAndConsumeRestore())
    }

    @Test
    fun duplicateAdvanceGuardBlocksSecondTriggerUntilNextCandidateRuns() {
        val tracker = AutoExtractTracker()
        tracker.beginCandidates("DEADBEEF", listOf(firstCandidate, secondCandidate))
        assertEquals(AutoExtractTracker.NextCandidateResult.Test(firstCandidate), tracker.nextCandidate())

        assertTrue(tracker.shouldAdvanceOnEvent(userDisconnected = false))
        assertTrue(tracker.markAdvanceScheduled())
        assertFalse(tracker.markAdvanceScheduled())
        assertFalse(tracker.shouldAdvanceOnEvent(userDisconnected = false))
        assertFalse(tracker.shouldAdvanceOnEvent(userDisconnected = true))
        assertFalse(tracker.shouldAdvanceOnEvent(userDisconnected = false, isNonFatalError = true))

        assertEquals(AutoExtractTracker.NextCandidateResult.Test(secondCandidate), tracker.nextCandidate())
        assertTrue(tracker.shouldAdvanceOnEvent(userDisconnected = false))
    }

    @Test
    fun beginCandidatesWithEmptyListDeactivatesWithoutRestore() {
        val tracker = AutoExtractTracker()
        tracker.beginScan()
        tracker.beginCandidates("DEADBEEF", emptyList())
        assertFalse(tracker.isActive)
        assertNull(tracker.cancelAndConsumeRestore())
    }

    @Test
    fun handshakeFailureAdvancesOnlyWhenAutoExtractActiveAndNotUserDisconnected() {
        assertEquals(
            PairingSessionDecisions.HandshakeFailureAction.ADVANCE_AUTO_EXTRACT,
            PairingSessionDecisions.decideHandshakeFailure(autoExtractActive = true, userDisconnected = false)
        )
        assertEquals(
            PairingSessionDecisions.HandshakeFailureAction.FAIL_SESSION,
            PairingSessionDecisions.decideHandshakeFailure(autoExtractActive = true, userDisconnected = true)
        )
        assertEquals(
            PairingSessionDecisions.HandshakeFailureAction.FAIL_SESSION,
            PairingSessionDecisions.decideHandshakeFailure(autoExtractActive = false, userDisconnected = false)
        )
    }

    @Test
    fun identifiesNonFatalAutoExtractErrors() {
        assertTrue(PairingSessionDecisions.isNonFatalAutoExtractError("MTU request failed: status=133"))
        assertFalse(PairingSessionDecisions.isNonFatalAutoExtractError("Connection state change: status=133"))
    }

    @Test
    fun autonomousBondNoneDecisionsHandleAllCases() {
        assertEquals(
            PairingSessionDecisions.AutonomousBondNoneAction.CLEAR_AND_FAIL_ERROR,
            PairingSessionDecisions.decideBondNoneAction(
                isAutonomousContext = true,
                autonomousRepairingInProgress = false,
                isAwaitingBond = true,
                currentStateIsBonding = false
            )
        )
        assertEquals(
            PairingSessionDecisions.AutonomousBondNoneAction.CLEAR_AND_FAIL_ERROR,
            PairingSessionDecisions.decideBondNoneAction(
                isAutonomousContext = false,
                autonomousRepairingInProgress = true,
                isAwaitingBond = false,
                currentStateIsBonding = true
            )
        )
        assertEquals(
            PairingSessionDecisions.AutonomousBondNoneAction.CLEAR_AND_LOG_ONLY,
            PairingSessionDecisions.decideBondNoneAction(
                isAutonomousContext = false,
                autonomousRepairingInProgress = true,
                isAwaitingBond = false,
                currentStateIsBonding = false
            )
        )
        assertEquals(
            PairingSessionDecisions.AutonomousBondNoneAction.IGNORE_NON_AUTONOMOUS,
            PairingSessionDecisions.decideBondNoneAction(
                isAutonomousContext = false,
                autonomousRepairingInProgress = false,
                isAwaitingBond = true,
                currentStateIsBonding = true
            )
        )
    }

    @Test
    fun keyMissingDecisionsHandleBondingAndIdleStates() {
        assertEquals(
            PairingSessionDecisions.KeyMissingAction.CLEAR_AND_FAIL_ERROR,
            PairingSessionDecisions.decideKeyMissingAction(
                isAwaitingBond = true,
                currentStateIsBonding = false,
                autonomousRepairingInProgress = false
            )
        )
        assertEquals(
            PairingSessionDecisions.KeyMissingAction.CLEAR_AND_FAIL_ERROR,
            PairingSessionDecisions.decideKeyMissingAction(
                isAwaitingBond = false,
                currentStateIsBonding = true,
                autonomousRepairingInProgress = false
            )
        )
        assertEquals(
            PairingSessionDecisions.KeyMissingAction.CLEAR_AND_FAIL_ERROR,
            PairingSessionDecisions.decideKeyMissingAction(
                isAwaitingBond = false,
                currentStateIsBonding = false,
                autonomousRepairingInProgress = true
            )
        )
        assertEquals(
            PairingSessionDecisions.KeyMissingAction.LOG_ONLY,
            PairingSessionDecisions.decideKeyMissingAction(
                isAwaitingBond = false,
                currentStateIsBonding = false,
                autonomousRepairingInProgress = false
            )
        )
    }

    @Test
    fun bondCompletedDecisionsAreIdempotent() {
        assertEquals(
            PairingSessionDecisions.BondCompletedAction.RECONNECT_AFTER_BONDING,
            PairingSessionDecisions.decideBondCompletedAction(isAwaitingBond = true, pairingStep = 5)
        )
        assertEquals(
            PairingSessionDecisions.BondCompletedAction.FINISH_ON_BONDED,
            PairingSessionDecisions.decideBondCompletedAction(isAwaitingBond = false, pairingStep = 5)
        )
        assertEquals(
            PairingSessionDecisions.BondCompletedAction.IGNORE_ALREADY_HANDLED,
            PairingSessionDecisions.decideBondCompletedAction(isAwaitingBond = false, pairingStep = 6)
        )
        assertEquals(
            PairingSessionDecisions.BondCompletedAction.WAIT_FOR_HANDSHAKE,
            PairingSessionDecisions.decideBondCompletedAction(isAwaitingBond = false, pairingStep = 2)
        )
    }
}
