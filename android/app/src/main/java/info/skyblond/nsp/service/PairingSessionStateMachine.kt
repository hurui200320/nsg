package info.skyblond.nsp.service

import info.skyblond.nsp.ble.protocol.SnapBridgeIdSolver

/**
 * Pure Kotlin tracker for SnapBridge device-ID auto-extraction lifecycle, candidate
 * progression, duplicate-trigger suppression, and safe fixed-ID rollback.
 */
class AutoExtractTracker {
    var isActive: Boolean = false
        private set

    private val queue = ArrayDeque<SnapBridgeIdSolver.Candidate>()
    private var originalFixedId: String? = null
    private var hasOriginalFixedIdSnapshot: Boolean = false
    private var fixedIdModified: Boolean = false
    private var advancePending: Boolean = false

    data class RestoreFixedId(val value: String?)

    sealed interface NextCandidateResult {
        data class Test(val candidate: SnapBridgeIdSolver.Candidate) : NextCandidateResult
        data class Exhausted(val restoreFixedId: RestoreFixedId?) : NextCandidateResult
    }

    fun beginScan() {
        queue.clear()
        originalFixedId = null
        hasOriginalFixedIdSnapshot = false
        fixedIdModified = false
        advancePending = false
        isActive = true
    }

    fun markScanEndedWithoutCandidates() {
        queue.clear()
        originalFixedId = null
        hasOriginalFixedIdSnapshot = false
        fixedIdModified = false
        advancePending = false
        isActive = false
    }

    fun beginCandidates(originalFixedId: String?, candidates: List<SnapBridgeIdSolver.Candidate>) {
        queue.clear()
        advancePending = false
        fixedIdModified = false
        if (candidates.isEmpty()) {
            this.originalFixedId = null
            hasOriginalFixedIdSnapshot = false
            isActive = false
            return
        }
        this.originalFixedId = originalFixedId
        hasOriginalFixedIdSnapshot = true
        queue.addAll(candidates)
        isActive = true
    }

    fun nextCandidate(): NextCandidateResult {
        advancePending = false
        val candidate = queue.removeFirstOrNull()
        if (candidate != null) {
            fixedIdModified = true
            return NextCandidateResult.Test(candidate)
        }
        val restore = consumeRestoreIfNeeded()
        isActive = false
        return NextCandidateResult.Exhausted(restore)
    }

    fun onStage2Accepted(): Boolean {
        if (!isActive) return false
        queue.clear()
        advancePending = false
        hasOriginalFixedIdSnapshot = false
        fixedIdModified = false
        originalFixedId = null
        isActive = false
        return true
    }

    fun shouldAdvanceOnEvent(
        userDisconnected: Boolean,
        isNonFatalError: Boolean = false
    ): Boolean = isActive && !userDisconnected && !isNonFatalError && !advancePending

    fun markAdvanceScheduled(): Boolean {
        if (!isActive || advancePending) return false
        advancePending = true
        return true
    }

    fun cancelAndConsumeRestore(): RestoreFixedId? {
        val restore = if (isActive) consumeRestoreIfNeeded() else null
        queue.clear()
        advancePending = false
        hasOriginalFixedIdSnapshot = false
        fixedIdModified = false
        originalFixedId = null
        isActive = false
        return restore
    }

    private fun consumeRestoreIfNeeded(): RestoreFixedId? {
        val restore = if (hasOriginalFixedIdSnapshot && fixedIdModified) {
            RestoreFixedId(originalFixedId)
        } else {
            null
        }
        hasOriginalFixedIdSnapshot = false
        fixedIdModified = false
        originalFixedId = null
        return restore
    }
}

/**
 * Pure decision helpers for pairing-session error handling and Android 17
 * autonomous re-pairing transitions.
 */
object PairingSessionDecisions {
    enum class HandshakeFailureAction {
        ADVANCE_AUTO_EXTRACT,
        FAIL_SESSION
    }

    enum class AutonomousBondNoneAction {
        IGNORE_NON_AUTONOMOUS,
        CLEAR_AND_LOG_ONLY,
        CLEAR_AND_FAIL_ERROR
    }

    enum class KeyMissingAction {
        CLEAR_AND_FAIL_ERROR,
        LOG_ONLY
    }

    enum class BondCompletedAction {
        RECONNECT_AFTER_BONDING,
        FINISH_ON_BONDED,
        IGNORE_ALREADY_HANDLED,
        WAIT_FOR_HANDSHAKE
    }

    fun decideHandshakeFailure(
        autoExtractActive: Boolean,
        userDisconnected: Boolean
    ): HandshakeFailureAction = if (autoExtractActive && !userDisconnected) {
        HandshakeFailureAction.ADVANCE_AUTO_EXTRACT
    } else {
        HandshakeFailureAction.FAIL_SESSION
    }

    fun isNonFatalAutoExtractError(errorMessage: String): Boolean =
        errorMessage.startsWith("MTU request failed")

    fun decideBondNoneAction(
        isAutonomousContext: Boolean,
        autonomousRepairingInProgress: Boolean,
        isAwaitingBond: Boolean,
        currentStateIsBonding: Boolean
    ): AutonomousBondNoneAction {
        if (!isAutonomousContext && !autonomousRepairingInProgress) {
            return AutonomousBondNoneAction.IGNORE_NON_AUTONOMOUS
        }
        return if (isAwaitingBond || currentStateIsBonding) {
            AutonomousBondNoneAction.CLEAR_AND_FAIL_ERROR
        } else {
            AutonomousBondNoneAction.CLEAR_AND_LOG_ONLY
        }
    }

    fun decideKeyMissingAction(
        isAwaitingBond: Boolean,
        currentStateIsBonding: Boolean,
        autonomousRepairingInProgress: Boolean
    ): KeyMissingAction = if (isAwaitingBond || currentStateIsBonding || autonomousRepairingInProgress) {
        KeyMissingAction.CLEAR_AND_FAIL_ERROR
    } else {
        KeyMissingAction.LOG_ONLY
    }

    fun decideBondCompletedAction(
        isAwaitingBond: Boolean,
        pairingStep: Int
    ): BondCompletedAction = when {
        isAwaitingBond -> BondCompletedAction.RECONNECT_AFTER_BONDING
        pairingStep == 5 -> BondCompletedAction.FINISH_ON_BONDED
        pairingStep >= 6 -> BondCompletedAction.IGNORE_ALREADY_HANDLED
        else -> BondCompletedAction.WAIT_FOR_HANDSHAKE
    }
}
