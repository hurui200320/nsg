package info.skyblond.nsp.ui

import android.Manifest
import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequiredPermissionsTest {

    @Test
    fun legacyAndroidUsesClassicBluetoothAndOmitsPostNotifications() {
        for (sdk in listOf(Build.VERSION_CODES.N, Build.VERSION_CODES.R)) {
            val permissions = RequiredPermissions.runtimeForSdk(sdk).toSet()
            assertTrue(Manifest.permission.BLUETOOTH in permissions)
            assertTrue(Manifest.permission.BLUETOOTH_ADMIN in permissions)
            assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in permissions)
            assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in permissions)
            assertFalse(Manifest.permission.BLUETOOTH_SCAN in permissions)
            assertFalse(Manifest.permission.POST_NOTIFICATIONS in permissions)
        }
    }

    @Test
    fun android12UsesModernBluetoothAndOmitsPostNotifications() {
        for (sdk in listOf(Build.VERSION_CODES.S, Build.VERSION_CODES.S_V2)) {
            val permissions = RequiredPermissions.runtimeForSdk(sdk).toSet()
            assertTrue(Manifest.permission.BLUETOOTH_SCAN in permissions)
            assertTrue(Manifest.permission.BLUETOOTH_CONNECT in permissions)
            assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in permissions)
            assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in permissions)
            assertFalse(Manifest.permission.POST_NOTIFICATIONS in permissions)
        }
    }

    @Test
    fun android13AndAboveIncludePostNotifications() {
        for (sdk in listOf(Build.VERSION_CODES.TIRAMISU, Build.VERSION_CODES.UPSIDE_DOWN_CAKE, Build.VERSION_CODES.BAKLAVA)) {
            val permissions = RequiredPermissions.runtimeForSdk(sdk).toSet()
            assertTrue(Manifest.permission.BLUETOOTH_SCAN in permissions)
            assertTrue(Manifest.permission.BLUETOOTH_CONNECT in permissions)
            assertTrue(Manifest.permission.POST_NOTIFICATIONS in permissions)
        }
    }
}
