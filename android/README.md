# NSG Android

English | [中文](README.zh-CN.md)

Use your Android phone to provide GPS location to a Nikon Z camera over Bluetooth, so every photo you take comes out geotagged. It runs quietly in the background and works alongside SnapBridge—you do not need to delete any existing pairing records.

## Features

- Pair with a new camera or reconnect to saved cameras (with an optional default camera for automatic connection on launch).
- Automatically take over an existing SnapBridge pairing so you can switch between SnapBridge and NSG without removing pairings on either side.
- Continuously send GPS and network location to your camera while keeping the connection alive in the background and reconnecting when the camera wakes up.
- Built-in event log so you can follow connection and matching progress at a glance.
- Follows your phone's system language (Chinese on Chinese systems, English otherwise).

## Install

Download `nsg.apk` from [Releases](https://github.com/hurui200320/nsg/releases) and install it.

On first launch, grant the requested permissions:

- **Location** — used to obtain your GPS coordinates.
- **Bluetooth** — used to connect to your camera.
- **Notifications** — required to keep the background connection running.
- **Battery optimization exemption** — on phones with aggressive battery management (especially many Chinese ROMs), also add the app to the autostart and background whitelist.

## Pair a camera

### Camera already paired with SnapBridge

This is the most common case.

1. Open the app and tap **Pair New Camera**.
2. Select your camera from the list.
3. Wait while the app automatically matches your camera's existing SnapBridge pairing record; progress appears in the log panel.
4. Once connected, the status changes to **Ready**.

*Note: If SnapBridge's data is cleared or the app is reinstalled, the previously stored fixed device ID becomes invalid. You do not need to delete any pairing records—simply tap "Pair New Camera" to connect again, and the app will automatically re-match it.*

### New pairing

Tap **Pair New Camera**, select your camera, and confirm the Bluetooth pairing prompt on your phone.

## Daily use

When the status shows **Ready**, your camera's LCD will display the GPS icon or coordinates. Photos taken from that point on will include location data in their EXIF information.

Once connected, you can switch to other apps or lock your phone. NSG stays active in the background, updates your location as you move, and reconnects automatically when your camera comes back in range.

## Advanced settings

Open the top-right menu and choose **Advanced settings**. Most users never need to change anything here.

- **Camera-side device name**: the controller name displayed on the camera (automatically generated in the SnapBridge format by default).
- **Fixed device ID**: the 16-hex SnapBridge identity (filled in automatically after a successful match).

## Known issues

- **Android 17 / Samsung scan failure**: Android 17 updated its Bluetooth pairing mechanism. Because the maintainer does not currently have an Android 17 device, on-device testing has not been possible yet, though the app already includes theoretical adaptations for it. On Samsung devices upgraded to Android 17 / One UI 9, you may encounter a scan registration failure (`Scan failed: 2`), often affecting SnapBridge at the same time; tap **Open Bluetooth settings** in the app to toggle Bluetooth off and back on, or reboot your phone, to recover. Feedback from Android 17 users via GitHub issues (with `adb logcat` logs) is welcome.
- **Camera LCD coordinate display**: Nikon cameras sometimes display fractional minutes incorrectly (for example, showing `51.002'` as `51.2'`). This is a display-only quirk in the camera firmware; the coordinates saved inside photo EXIF data are accurate.
- **Aggressive background killers**: On some Chinese Android ROMs, the system may still stop background apps unless battery optimization exemption and autostart whitelisting are both enabled.

## Compatibility & current version

- **Current version**: 1.0.3
- **Cameras**: Tested on a Nikon Z7 II. Should work with any Nikon camera supporting SnapBridge Bluetooth smart-device mode (Z-mount mirrorless cameras and Bluetooth-enabled late DSLRs). Wi-Fi-only cameras are not supported.
- **Phones**: Requires Android 7.0 (API 24) or newer. Tested on Huawei Mate 40 Pro and Huawei MatePad Pro 10.8.

## Build & project info

Local release builds are unsigned by default, so a clean checkout can build without a keystore:

```bash
cd android
./gradlew assembleRelease
```

The output is `app/build/outputs/apk/release/app-release-unsigned.apk`.

To build a signed release APK locally, set `NSG_SIGN_RELEASE=true` along with `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`, then run `./gradlew assembleRelease` (output: `app/build/outputs/apk/release/app-release.apk`). Official release APKs are currently built and signed locally and uploaded manually to GitHub Releases.

This app is the Android implementation of [hurui200320/nsg](https://github.com/hurui200320/nsg), built on the SnapBridge protocol reverse engineering from [gkoh/furble](https://github.com/gkoh/furble) and the device-ID recovery algorithm in [snapbridge-id-extractor](https://github.com/HowenXu/snapbridge-id-extractor).

Licensed under the terms in the repository root. See [CONTRIBUTORS.md](../CONTRIBUTORS.md) for contributors.
