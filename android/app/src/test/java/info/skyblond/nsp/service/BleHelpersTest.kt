package info.skyblond.nsp.service

import android.bluetooth.le.ScanSettings
import info.skyblond.nsp.ble.protocol.SnapBridgeIdSolver
import info.skyblond.nsp.data.PairedCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleHelpersTest {

    private val savedCamera = PairedCamera(
        name = "Z7_2_1234567",
        address = "AA:BB:CC:DD:EE:FF",
        addressType = 2,
        device = 0x244B5D44L,
        nonce = 0x981064F7L,
        controllerName = "Android_Test_0001"
    )

    @Test
    fun matchesSavedCameraByExactOrCaseInsensitiveName() {
        assertTrue(BleHelpers.matchesSavedCamera("Z7_2_1234567", null, savedCamera, null))
        assertTrue(BleHelpers.matchesSavedCamera(" z7_2_1234567 ", null, savedCamera, null))
    }

    @Test
    fun matchesSavedCameraByTruncatedPrefix() {
        assertTrue(BleHelpers.matchesSavedCamera("Z7_2_12", null, savedCamera, null))
        assertFalse(BleHelpers.matchesSavedCamera("Z7_", null, savedCamera, null))
    }

    @Test
    fun matchesSavedCameraByDeviceIdOnlyWhenNameIsMissingOrBlank() {
        assertTrue(BleHelpers.matchesSavedCamera(null, savedCamera.device, savedCamera, null))
        assertTrue(BleHelpers.matchesSavedCamera("   ", savedCamera.device, savedCamera, null))
        assertTrue(BleHelpers.matchesSavedCamera(null, 0x11223344L, savedCamera, 0x11223344L))
    }

    @Test
    fun rejectsDifferentCameraNameEvenWhenDeviceIdMatches() {
        assertFalse(BleHelpers.matchesSavedCamera("Z8_9999999", savedCamera.device, savedCamera, null))
        assertFalse(BleHelpers.matchesSavedCamera("Z8_9999999", 0x11223344L, savedCamera, 0x11223344L))
    }

    @Test
    fun rejectsUnmatchedOrMissingIdentity() {
        assertFalse(BleHelpers.matchesSavedCamera(null, null, savedCamera, null))
        assertFalse(BleHelpers.matchesSavedCamera(null, 0xDEADBEEFL, savedCamera, null))
    }

    @Test
    fun matchesAutoExtractCameraByNameOrAdvertisedId() {
        assertTrue(BleHelpers.matchesAutoExtractCamera("Z7_2_1234567", 0x99887766L, savedCamera, null))
        assertTrue(BleHelpers.matchesAutoExtractCamera("Z7_2_RENAMED", savedCamera.device, savedCamera, null))
        val legacySaved = savedCamera.copy(name = "AA:BB:CC:DD:EE:FF")
        assertTrue(BleHelpers.matchesAutoExtractCamera("Z 7II", legacySaved.device, legacySaved, null))
        assertTrue(BleHelpers.matchesAutoExtractCamera("Nikon", 0x11223344L, legacySaved, 0x11223344L))
    }

    @Test
    fun rejectsAutoExtractCameraWithoutAdvertisedIdOrMatch() {
        assertFalse(BleHelpers.matchesAutoExtractCamera("Z7_2_1234567", null, savedCamera, null))
        assertFalse(BleHelpers.matchesAutoExtractCamera("Z8_9999999", 0xDEADBEEFL, savedCamera, 0x11223344L))
    }

    @Test
    fun classifiesScanFailuresCorrectly() {
        assertEquals(BleHelpers.ScanFailureKind.ALREADY_STARTED, BleHelpers.classifyScanFailure(1))
        assertEquals(BleHelpers.ScanFailureKind.REGISTRATION_FAILED, BleHelpers.classifyScanFailure(2))
        assertEquals(BleHelpers.ScanFailureKind.INTERNAL_ERROR, BleHelpers.classifyScanFailure(3))
        assertEquals(BleHelpers.ScanFailureKind.FEATURE_UNSUPPORTED, BleHelpers.classifyScanFailure(4))
        assertEquals(BleHelpers.ScanFailureKind.OUT_OF_HARDWARE_RESOURCES, BleHelpers.classifyScanFailure(5))
        assertEquals(BleHelpers.ScanFailureKind.SCANNING_TOO_FREQUENTLY, BleHelpers.classifyScanFailure(6))
        assertEquals(BleHelpers.ScanFailureKind.UNKNOWN, BleHelpers.classifyScanFailure(0))
        assertEquals(BleHelpers.ScanFailureKind.UNKNOWN, BleHelpers.classifyScanFailure(99))
    }

    @Test
    fun scanFailureResetAndAbortFlagsMatchCodes() {
        assertTrue(BleHelpers.scanFailureSuggestsBluetoothReset(2))
        assertTrue(BleHelpers.scanFailureSuggestsBluetoothReset(5))
        for (code in listOf(1, 3, 4, 6, 99)) {
            assertFalse(BleHelpers.scanFailureSuggestsBluetoothReset(code))
        }

        assertTrue(BleHelpers.scanFailureShouldAbortReconnectRetry(2))
        assertTrue(BleHelpers.scanFailureShouldAbortReconnectRetry(5))
        assertTrue(BleHelpers.scanFailureShouldAbortReconnectRetry(6))
        for (code in listOf(1, 3, 4, 99)) {
            assertFalse(BleHelpers.scanFailureShouldAbortReconnectRetry(code))
        }
    }

    @Test
    fun detectsAutonomousRepairingContextOnly() {
        assertEquals(0, BleHelpers.PAIRING_CONTEXT_USER_PARTICIPATION_REQUESTED)
        assertEquals(1, BleHelpers.PAIRING_CONTEXT_USER_APPROVAL_REQUESTED)
        assertEquals(2, BleHelpers.PAIRING_CONTEXT_REPAIRING)
        assertTrue(BleHelpers.isAutonomousRepairing(BleHelpers.PAIRING_CONTEXT_REPAIRING))
        assertFalse(BleHelpers.isAutonomousRepairing(BleHelpers.PAIRING_CONTEXT_UNKNOWN))
        assertFalse(BleHelpers.isAutonomousRepairing(BleHelpers.PAIRING_CONTEXT_USER_PARTICIPATION_REQUESTED))
        assertFalse(BleHelpers.isAutonomousRepairing(BleHelpers.PAIRING_CONTEXT_USER_APPROVAL_REQUESTED))
    }

    @Test
    fun prioritizesCandidatesNearInstallAndCurrentTime() {
        val windowStart = 1_000L
        val windowEnd = 10_000L
        val nearStart = SnapBridgeIdSolver.Candidate(1_200L, "0102030405060708")
        val middle = SnapBridgeIdSolver.Candidate(5_500L, "1112131415161718")
        val nearEnd = SnapBridgeIdSolver.Candidate(9_900L, "2122232425262728")

        val ordered = BleHelpers.prioritizeAutoExtractCandidates(
            listOf(middle, nearStart, nearEnd),
            windowStartMs = windowStart,
            windowEndMs = windowEnd
        )
        assertEquals(listOf(nearEnd, nearStart, middle), ordered)
    }

    @Test
    fun detectsAndroid17OrHigherByApiLevel() {
        for (sdk in listOf(24, 31, 36)) {
            assertFalse(BleHelpers.isAndroid17OrHigher(sdk))
        }
        for (sdk in listOf(37, 38)) {
            assertTrue(BleHelpers.isAndroid17OrHigher(sdk))
        }
    }

    @Test
    fun keepsBalancedReconnectScanBelowAndroid17AndWhenScreenOn() {
        val balanced = BleHelpers.ReconnectScanConfig(
            scanMode = ScanSettings.SCAN_MODE_BALANCED,
            reportDelayMillis = 0L,
            periodicRestart = true
        )
        for (sdk in listOf(24, 31, 36)) {
            for (screenOn in listOf(true, false)) {
                for (batch in listOf(true, false)) {
                    assertEquals(balanced, BleHelpers.reconnectScanConfigFor(sdk, screenOn, batch))
                }
            }
        }
        assertEquals(balanced, BleHelpers.reconnectScanConfigFor(37, isScreenOn = true, batchSupported = true))
        assertEquals(balanced, BleHelpers.reconnectScanConfigFor(37, isScreenOn = true, batchSupported = false))
    }

    @Test
    fun usesLowPowerReconnectScanOffScreenOnAndroid17() {
        assertEquals(
            BleHelpers.ReconnectScanConfig(
                scanMode = ScanSettings.SCAN_MODE_LOW_POWER,
                reportDelayMillis = BleHelpers.ANDROID_17_BATCH_REPORT_DELAY_MS,
                periodicRestart = false
            ),
            BleHelpers.reconnectScanConfigFor(37, isScreenOn = false, batchSupported = true)
        )
        assertEquals(
            BleHelpers.ReconnectScanConfig(
                scanMode = ScanSettings.SCAN_MODE_LOW_POWER,
                reportDelayMillis = 0L,
                periodicRestart = true
            ),
            BleHelpers.reconnectScanConfigFor(37, isScreenOn = false, batchSupported = false)
        )
    }

    @Test
    fun actionKeyMissingMatchesApiConstant() {
        assertEquals("android.bluetooth.device.action.KEY_MISSING", BleHelpers.ACTION_KEY_MISSING)
    }

    @Test
    fun selectBondedClassicAddressPrefersStoredAddressThenFallsBackToName() {
        val bonded = listOf(
            "11:22:33:44:55:66" to "Unrelated Headset",
            "AA:BB:CC:DD:EE:02" to "Z_30_0000001",
            "AA:BB:CC:DD:EE:03" to "Android_Test_0001"
        )
        assertEquals(
            "AA:BB:CC:DD:EE:02",
            BleHelpers.selectBondedClassicAddress(
                bondedDevices = bonded,
                preferredClassicAddress = "aa:bb:cc:dd:ee:02",
                bleName = "Z7_2_1234567",
                savedCameraName = "Z7_2_1234567",
                controllerName = "Android_Test_0001"
            )
        )
        assertEquals(
            "AA:BB:CC:DD:EE:03",
            BleHelpers.selectBondedClassicAddress(
                bondedDevices = bonded,
                preferredClassicAddress = null,
                bleName = "Z7_2_1234567",
                savedCameraName = "Z7_2_1234567",
                controllerName = "Android_Test_0001"
            )
        )
        assertEquals(
            null,
            BleHelpers.selectBondedClassicAddress(
                bondedDevices = bonded,
                preferredClassicAddress = "FF:FF:FF:FF:FF:FF",
                bleName = "Z8_9999999",
                savedCameraName = "Z8_9999999",
                controllerName = "Android_Other_9999"
            )
        )
    }

    @Test
    fun isRelevantBondAddressMatchesAnyKnownAddressIgnoringCase() {
        assertTrue(
            BleHelpers.isRelevantBondAddress(
                candidateAddress = "aa:bb:cc:dd:ee:04",
                "AA:BB:CC:DD:EE:01",
                null,
                "   ",
                "AA:BB:CC:DD:EE:04"
            )
        )
        assertFalse(BleHelpers.isRelevantBondAddress(null, "AA:BB:CC:DD:EE:01"))
        assertFalse(BleHelpers.isRelevantBondAddress("  ", "AA:BB:CC:DD:EE:01"))
        assertFalse(BleHelpers.isRelevantBondAddress("FF:FF:FF:FF:FF:FF", "AA:BB:CC:DD:EE:01", null))
    }

    @Test
    fun selectAutonomousBondTargetAddressFollowsClassicPriorityOrder() {
        assertEquals(
            "AA:00:00:00:00:01",
            BleHelpers.selectAutonomousBondTargetAddress(
                autonomousRepairingAddress = "AA:00:00:00:00:01",
                classicDeviceAddress = "AA:00:00:00:00:02",
                savedClassicAddress = "AA:00:00:00:00:03",
                classicBondedAddress = "AA:00:00:00:00:04",
                bleAddress = "AA:00:00:00:00:05"
            )
        )
        assertEquals(
            "AA:00:00:00:00:03",
            BleHelpers.selectAutonomousBondTargetAddress(
                autonomousRepairingAddress = null,
                classicDeviceAddress = " ",
                savedClassicAddress = "AA:00:00:00:00:03",
                classicBondedAddress = "AA:00:00:00:00:04",
                bleAddress = "AA:00:00:00:00:05"
            )
        )
        assertEquals(
            "AA:00:00:00:00:04",
            BleHelpers.selectAutonomousBondTargetAddress(
                autonomousRepairingAddress = null,
                classicDeviceAddress = null,
                savedClassicAddress = null,
                classicBondedAddress = "AA:00:00:00:00:04",
                bleAddress = "AA:00:00:00:00:05"
            )
        )
        assertEquals(
            "AA:00:00:00:00:05",
            BleHelpers.selectAutonomousBondTargetAddress(
                autonomousRepairingAddress = null,
                classicDeviceAddress = null,
                savedClassicAddress = null,
                classicBondedAddress = null,
                bleAddress = "AA:00:00:00:00:05"
            )
        )
    }
}
