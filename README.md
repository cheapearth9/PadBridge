# Pad Bridge

Android app that turns your phone into a Bluetooth HID gamepad (plus keyboard fallback) for an iPhone/iPad, and feeds it from any controller Android can see (USB/OTG wired, Bluetooth, MFi-style).

controller --(USB or BT)--> Android --(Bluetooth HID device)--> iPhone/iPad

## Build
Open this folder in Android Studio (Hedgehog or newer), let it sync, run on a phone. Android 9+ (API 28). No third-party dependencies.

## Use
1. Open the app, allow Bluetooth permission.
2. Tap "Make discoverable". On the iPhone/iPad: Settings > Bluetooth > tap the Android phone's name, accept pairing on both.
3. Back in the app: Refresh, pick the iDevice, Connect.
4. Press buttons on the controller. Keep the app in the foreground (Android only delivers controller input to the focused window).
5. If a game ignores the gamepad, switch to Keyboard mode (left stick = WASD, d-pad = arrows, A=Space, B=Enter, X=E, Y=Q, L1=Z, R1=X, Start=Esc, Select=Tab).

## Settings
Open Settings in the app to pick a profile: Generic gamepad, Xbox (One S layout), DualShock 4 / DualSense (basic report) or Keyboard. Changing it re-registers the HID descriptor; Forget and re-pair the phone on the iDevice afterwards.

## CI
GitHub Actions builds `app-debug.apk` on every push (Actions tab > latest run > Artifacts).

## Known limits
- Android cannot set the Bluetooth vendor/product ID, and iOS may use that to decide whether a device is an Xbox or PlayStation controller. The profiles copy the report layout only, so iOS may still not treat it as that controller.
- Needs a phone whose firmware exposes the HID Device profile (most Pixel/Samsung on Android 9+; some OEM builds, e.g. certain Xiaomi/Huawei, don't).
- Gamepad mode uses a generic HID gamepad descriptor. iOS GameController recognises only certain controllers (MFi, Xbox, PlayStation, Switch Pro, plus whatever HID the game itself reads), so some games may not see it. Untested on real hardware. If that happens, the next step is to change `HidDescriptors.kt` to mimic a recognised controller's descriptor/VID/PID.
- Wired controllers work only if Android's own HID driver handles them (most do). Controllers needing a vendor USB protocol would need a raw UsbManager driver, not included.
- No rumble, motion, touchpad or battery passthrough.
- Written without access to an Android SDK, so it has not been compiled; expect to fix small build errors.
