package info.skyblond.nsp.service

import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import info.skyblond.nsp.R
import info.skyblond.nsp.ble.protocol.SnapBridgeIdSolver
import info.skyblond.nsp.data.PairedCamera
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Random
import kotlin.math.abs

/** Small, dependency-free helpers shared by the pairing session and the service. */
object BleHelpers {
    const val DEFAULT_CONTROLLER_NAME = "nsg-poc"

    const val ANDROID_17_API_LEVEL = 37
    const val ANDROID_17_BATCH_REPORT_DELAY_MS = 5_000L

    data class ReconnectScanConfig(
        val scanMode: Int,
        val reportDelayMillis: Long,
        val periodicRestart: Boolean
    )

    fun isAndroid17OrHigher(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
        sdkInt >= ANDROID_17_API_LEVEL

    /**
     * Computes BLE reconnect scan settings. On Android 16 and below, keeps the existing
     * BALANCED scan with periodic restarts unchanged. On Android 17+ (API 37+), switches
     * screen-off reconnect scans to LOW_POWER (with 5s offloaded batching when supported)
     * to stay within Android 17's per-app off-screen scan allowance.
     */
    fun reconnectScanConfigFor(
        sdkInt: Int,
        isScreenOn: Boolean,
        batchSupported: Boolean
    ): ReconnectScanConfig {
        if (!isAndroid17OrHigher(sdkInt) || isScreenOn) {
            return ReconnectScanConfig(
                scanMode = ScanSettings.SCAN_MODE_BALANCED,
                reportDelayMillis = 0L,
                periodicRestart = true
            )
        }
        return if (batchSupported) {
            ReconnectScanConfig(
                scanMode = ScanSettings.SCAN_MODE_LOW_POWER,
                reportDelayMillis = ANDROID_17_BATCH_REPORT_DELAY_MS,
                periodicRestart = false
            )
        } else {
            ReconnectScanConfig(
                scanMode = ScanSettings.SCAN_MODE_LOW_POWER,
                reportDelayMillis = 0L,
                periodicRestart = true
            )
        }
    }

    // Android 16/17 (API 36+/37) autonomous re-pairing constants (compileSdk is 36.1).
    const val ACTION_KEY_MISSING = "android.bluetooth.device.action.KEY_MISSING"
    const val EXTRA_PAIRING_CONTEXT = "android.bluetooth.device.extra.PAIRING_CONTEXT"
    const val PAIRING_CONTEXT_UNKNOWN = -1
    const val PAIRING_CONTEXT_USER_PARTICIPATION_REQUESTED = 0
    const val PAIRING_CONTEXT_USER_APPROVAL_REQUESTED = 1
    const val PAIRING_CONTEXT_REPAIRING = 2

    enum class ScanFailureKind {
        ALREADY_STARTED,
        REGISTRATION_FAILED,
        INTERNAL_ERROR,
        FEATURE_UNSUPPORTED,
        OUT_OF_HARDWARE_RESOURCES,
        SCANNING_TOO_FREQUENTLY,
        UNKNOWN
    }

    fun isAutonomousRepairing(pairingContext: Int): Boolean =
        pairingContext == PAIRING_CONTEXT_REPAIRING

    fun classifyScanFailure(errorCode: Int): ScanFailureKind = when (errorCode) {
        1 -> ScanFailureKind.ALREADY_STARTED
        2 -> ScanFailureKind.REGISTRATION_FAILED
        3 -> ScanFailureKind.INTERNAL_ERROR
        4 -> ScanFailureKind.FEATURE_UNSUPPORTED
        5 -> ScanFailureKind.OUT_OF_HARDWARE_RESOURCES
        6 -> ScanFailureKind.SCANNING_TOO_FREQUENTLY
        else -> ScanFailureKind.UNKNOWN
    }

    fun scanFailureSuggestsBluetoothReset(errorCode: Int): Boolean =
        when (classifyScanFailure(errorCode)) {
            ScanFailureKind.REGISTRATION_FAILED,
            ScanFailureKind.OUT_OF_HARDWARE_RESOURCES -> true
            else -> false
        }

    fun scanFailureShouldAbortReconnectRetry(errorCode: Int): Boolean =
        when (classifyScanFailure(errorCode)) {
            ScanFailureKind.REGISTRATION_FAILED,
            ScanFailureKind.OUT_OF_HARDWARE_RESOURCES,
            ScanFailureKind.SCANNING_TOO_FREQUENTLY -> true
            else -> false
        }

    fun formatScanFailure(context: Context, errorCode: Int): String =
        when (classifyScanFailure(errorCode)) {
            ScanFailureKind.ALREADY_STARTED ->
                context.getString(R.string.log_scan_failed_already_started, errorCode)
            ScanFailureKind.REGISTRATION_FAILED ->
                context.getString(R.string.log_scan_failed_registration, errorCode)
            ScanFailureKind.INTERNAL_ERROR ->
                context.getString(R.string.log_scan_failed_internal, errorCode)
            ScanFailureKind.FEATURE_UNSUPPORTED ->
                context.getString(R.string.log_scan_failed_unsupported, errorCode)
            ScanFailureKind.OUT_OF_HARDWARE_RESOURCES ->
                context.getString(R.string.log_scan_failed_hw_resources, errorCode)
            ScanFailureKind.SCANNING_TOO_FREQUENTLY ->
                context.getString(R.string.log_scan_failed_too_frequent, errorCode)
            ScanFailureKind.UNKNOWN ->
                context.getString(R.string.log_scan_failed, errorCode)
        }

    /**
     * Orders candidates by proximity to either the initial install timestamp or the
     * current time, so both original installs and recent clear-data re-pairings are
     * tested before middle timestamps.
     */
    fun prioritizeAutoExtractCandidates(
        candidates: List<SnapBridgeIdSolver.Candidate>,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<SnapBridgeIdSolver.Candidate> =
        candidates.sortedWith(
            compareBy<SnapBridgeIdSolver.Candidate> { candidate ->
                minOf(
                    abs(candidate.seed - windowStartMs),
                    abs(candidate.seed - windowEndMs)
                )
            }.thenBy { it.seed }
        )

    /**
     * Case-insensitive exact match, or one name being a prefix of the other (some ROMs
     * truncate device names over classic discovery). A bare contains() check could match
     * an unrelated device whose name merely embeds the target string.
     */
    fun namesMatch(foundName: String?, targetName: String?): Boolean {
        if (foundName.isNullOrBlank() || targetName.isNullOrBlank()) return false
        val a = foundName.trim().lowercase(Locale.ROOT)
        val b = targetName.trim().lowercase(Locale.ROOT)
        val (shorter, longer) = if (a.length <= b.length) a to b else b to a
        return a == b || (shorter.length >= 4 && longer.startsWith(shorter))
    }

    /**
     * Returns whether a scan result matches [camera]. Prefer matching by name; only fall back
     * to the advertised Nikon device ID when the advertisement omits a name, so a different
     * camera sharing the same expected controller ID is not selected by mistake.
     */
    fun matchesSavedCamera(
        name: String?,
        advertisedId: Long?,
        camera: PairedCamera,
        fixedDeviceId: Long?
    ): Boolean {
        if (namesMatch(name, camera.name)) return true
        val idMatched = advertisedId != null &&
            (advertisedId == camera.device || advertisedId == fixedDeviceId)
        return name.isNullOrBlank() && idMatched
    }

    /**
     * Returns whether a scan result matches [camera] during explicit SnapBridge ID
     * auto-extraction. Requires an advertised Nikon device ID, and accepts a match on
     * either the camera name or the expected device ID so renamed cameras or legacy
     * MAC/placeholder saved names do not time out.
     */
    fun matchesAutoExtractCamera(
        name: String?,
        advertisedId: Long?,
        camera: PairedCamera,
        fixedDeviceId: Long?
    ): Boolean {
        if (advertisedId == null) return false
        if (namesMatch(name, camera.name)) return true
        return advertisedId == camera.device || advertisedId == fixedDeviceId
    }

    /**
     * Picks the best matching classic Bluetooth bond address from [bondedDevices]
     * (each entry is `address to name`). Prefers [preferredClassicAddress] because
     * some cameras keep their own advertised name in the system bond list instead of
     * the controller name; falls back to name matching when absent.
     */
    fun selectBondedClassicAddress(
        bondedDevices: Collection<Pair<String, String?>>,
        preferredClassicAddress: String?,
        bleName: String?,
        savedCameraName: String?,
        controllerName: String?
    ): String? {
        if (!preferredClassicAddress.isNullOrBlank()) {
            bondedDevices.firstOrNull { (address, _) ->
                address.equals(preferredClassicAddress, ignoreCase = true)
            }?.let { return it.first }
        }
        return bondedDevices.firstOrNull { (_, name) ->
            namesMatch(name, bleName) ||
                namesMatch(name, savedCameraName) ||
                namesMatch(name, controllerName)
        }?.first
    }

    /**
     * Returns whether [candidateAddress] matches any non-blank address in [knownAddresses]
     * (case-insensitive), keeping broadcast relevance checks consistent across bonding paths.
     */
    fun isRelevantBondAddress(
        candidateAddress: String?,
        vararg knownAddresses: String?
    ): Boolean {
        if (candidateAddress.isNullOrBlank()) return false
        return knownAddresses.any { known ->
            !known.isNullOrBlank() && known.equals(candidateAddress, ignoreCase = true)
        }
    }

    /**
     * Selects the best Bluetooth address to poll during Android 17 autonomous re-pairing,
     * preferring the classic bond address reported by the system over the random BLE address.
     */
    fun selectAutonomousBondTargetAddress(
        autonomousRepairingAddress: String?,
        classicDeviceAddress: String?,
        savedClassicAddress: String?,
        classicBondedAddress: String?,
        bleAddress: String?
    ): String? = listOf(
        autonomousRepairingAddress,
        classicDeviceAddress,
        savedClassicAddress,
        classicBondedAddress,
        bleAddress
    ).firstOrNull { !it.isNullOrBlank() }

    /**
     * SnapBridge-style controller name: "Android_" + sanitized Build.MODEL + "_%04d".
     */
    fun generateSnapBridgeControllerName(): String {
        val model = Build.MODEL.replace(Regex("[^\\x21-\\x7e]"), "_")
        val suffix = String.format(Locale.US, "_%04d", Random().nextInt(10000))
        val clientName = if (model.length > 31 - suffix.length) {
            model.substring(0, 31 - suffix.length) + suffix
        } else {
            model + suffix
        }
        return "Android_" + clientName
    }

    fun formatTimestamp(ms: Long): String {
        return try {
            Instant.ofEpochMilli(ms)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        } catch (_: Exception) {
            ms.toString()
        }
    }

    fun formatManufacturerData(record: ScanRecord?): String {
        val data = record?.manufacturerSpecificData ?: return ""
        if (data.size() == 0) return "none"
        val sb = StringBuilder()
        for (i in 0 until data.size()) {
            val key = data.keyAt(i)
            val bytes = data.get(key) ?: continue
            sb.append("company=0x%04X ".format(key))
            sb.append(bytes.joinToString(" ") { "%02x".format(it) })
            if (i < data.size() - 1) sb.append("; ")
        }
        return sb.toString()
    }

    /**
     * Nikon cameras advertise the controller device ID they expect in manufacturer data:
     * company 0x0399 (Nikon) + 4-byte little-endian device ID. Returns null when absent.
     */
    fun extractAdvertisedDeviceId(record: ScanRecord?): Long? {
        val data = record?.manufacturerSpecificData ?: return null
        for (i in 0 until data.size()) {
            if (data.keyAt(i) != 0x0399) continue
            val bytes = data.get(data.keyAt(i)) ?: continue
            if (bytes.size < 4) return null
            return ((bytes[0].toLong() and 0xFF) or
                    ((bytes[1].toLong() and 0xFF) shl 8) or
                    ((bytes[2].toLong() and 0xFF) shl 16) or
                    ((bytes[3].toLong() and 0xFF) shl 24)) and 0xFFFFFFFFL
        }
        return null
    }

    /** Parses the flattened manufacturer data held by [info.skyblond.nsp.data.DiscoveredCamera]. */
    fun extractAdvertisedDeviceId(data: ByteArray?): Long? {
        if (data == null || data.size < 6) return null
        val company = (data[0].toLong() and 0xFF) or ((data[1].toLong() and 0xFF) shl 8)
        if (company != 0x0399L) return null
        return ((data[2].toLong() and 0xFF) or
                ((data[3].toLong() and 0xFF) shl 8) or
                ((data[4].toLong() and 0xFF) shl 16) or
                ((data[5].toLong() and 0xFF) shl 24)) and 0xFFFFFFFFL
    }
}

fun ByteArray.toHex(): String =
    joinToString(" ") { "%02x".format(it) }

fun Long.toHexString(): String =
    "0x%016x".format(this)
