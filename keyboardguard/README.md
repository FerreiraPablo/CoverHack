# Keyboard Guard (`com.opencode.imeguard`)

Small companion app for the Galaxy Z Flip 6 cover-screen setup. It automatically disables the
on-screen keyboards while a physical (Bluetooth/USB) keyboard is connected, and restores them when
the physical keyboard disconnects.

## Behaviour

- Detects external, non-virtual input devices exposing `SOURCE_KEYBOARD` (for example the Bluetooth
  `M4 Keyboard`), via `InputManager.InputDeviceListener` plus a 2 s safety poll.
- Physical keyboard **connected**: saves the current `enabled_input_methods` and
  `default_input_method` values, then clears both so no soft keyboard appears.
- Physical keyboard **disconnected**: restores the saved IMEs (Gboard + Google voice typing) and sets
  Gboard as the default IME.
- Runs as a foreground service (`ImeGuardService`), restarts with `START_STICKY`, and auto-starts on
  `BOOT_COMPLETED`.
- Has a small launcher UI showing permission/service/keyboard/IME status with Start, Stop and Sync
  Now buttons.

## Build

Requires `javac`, `python3` and the Android SDK build-tools/platform tools (`aapt2`, `d8`,
`zipalign`, `apksigner`). The script defaults to `/opt/android-sdk`; override with `ANDROID_SDK`.

```sh
bash build.sh
# builds KeyboardGuard.apk (debug-signed)
```

`targetSdkVersion` is 33 on purpose: Android 14 blocks reading `Settings.Secure.ENABLED_INPUT_METHODS`
for apps targeting 34+.

## Install

```sh
adb install -r KeyboardGuard.apk
adb shell pm grant com.opencode.imeguard android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant com.opencode.imeguard android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +com.opencode.imeguard
adb shell am start -n com.opencode.imeguard/.MainActivity
```

The `WRITE_SECURE_SETTINGS` grant is a one-time privileged grant (development permission) and is
required so the app can write the IME secure settings itself.

## Cover screen

`com.opencode.imeguard` is listed in `daemon/allow_extra.txt`, so `.\coverhack.ps1 allow-curated`
(or `allow-add com.opencode.imeguard` on an already configured phone) keeps it allowed on the
cover display. Launch it there with:

```sh
adb shell am start --display 1 -n com.opencode.imeguard/.MainActivity
```
