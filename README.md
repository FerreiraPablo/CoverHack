# CoverHack

[![Build APK](https://github.com/FerreiraPablo/CoverHack/actions/workflows/build.yml/badge.svg)](https://github.com/FerreiraPablo/CoverHack/actions/workflows/build.yml)

Android companion app for using a **Samsung Galaxy Z Flip 6 (SM-F741U)** entirely from its cover
screen (FlexWindow, display 1) — especially useful when the inner screen is broken or you just want
to stay folded.

The app bundles the `coverhackd` native daemon and drives it through
[Shizuku](https://shizuku.rikka.app/) (no root required). It replaces the old PC/ADB workflow: after
the one-time Shizuku setup, the phone can deploy and control everything on its own.

- Package: `com.ferreirapablo.coverhack`
- Version: `2.4.1` (`versionCode 9`)
- Min Android: API 29 (tested on Android 14 / One UI 6.1.1)
- `targetSdkVersion` 33 (required so `Settings.Secure.ENABLED_INPUT_METHODS` remains readable on
  Android 14+)

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/home.png" width="240" alt="Home tab"/>
  <img src="docs/screenshots/cover.png" width="240" alt="Cover tab"/>
  <img src="docs/screenshots/keys.png" width="240" alt="Keys tab"/>
</p>

---

## Purpose

Samsung's cover screen normally only allows a small curated set of apps, hides launchers and treats
many screens as “open phone to continue”. CoverHack works around those limits on a stock, unrooted,
bootloader-locked Z Flip 6:

- allows a curated set of apps (and optional full mode) on the cover screen while keeping MultiStar
  usable;
- controls cover app density, gesture navigation and the One UI taskbar;
- adds cover rotation controls and swipe-up-and-hold Recents;
- shows any user-selected installed HOME launcher on the unlocked cover home (if none was picked
  yet, it follows the phone's current default HOME launcher);
- turns off on-screen keyboards automatically while a physical keyboard is connected;
- makes every action available from a compact Material 3 UI that fits the 748×720 cover display.

The native daemon runs as uid 2000 (`shell`). A normal app cannot read `/dev/input`, run `wm`/`am`,
`logcat` or `dumpsys`, so CoverHack uses Shizuku as a shell-UID backend.

---

## Features

### Home
- Daemon status: lid state, cover rotation, auto-launcher, swipe-up-hold Recents, physical keyboard count.
- **Start / Restart** and **Stop** the daemon.
- Quick actions: **Recents**, **Launcher**, **Reset 0°**, and rotation buttons **0° / 90° / 180° / 270°**.
- Automation toggles:
  - **Auto-start daemon** — deploy and start `coverhackd` as soon as Shizuku is ready.
  - **Auto launcher** — open the selected launcher when the unlocked cover home gains focus.
  - **Swipe-up Recents** — enable/disable the cover touchscreen swipe-up-and-hold Recents trigger.

### Cover
- **Cover launcher** — pick any installed HOME launcher (Niagara, Lawnchair, Samsung One UI Home,
  etc.). Nothing is hardcoded: when no explicit choice is saved, CoverHack resolves the phone's
  current default HOME launcher dynamically. The choice is saved to
  `/data/local/tmp/coverhack/launcher.conf`. **Open now** launches it on display 1.
- **Allow list** — shows the current total/launchable/extra counts:
  - **Curated** — rebuilds the curated list from installed launchable apps plus
    `legacy/daemon/allow_extra.txt`, excluding `allow_exclude.txt`, and re-enables MultiStar.
  - **Add package / Remove package** — on-demand package edits (same 280-entry safety limit under
    MultiStar's 288-icon widget budget).
  - **Full mode** — allows all installed packages, disables MultiStar and enables the daemon guard
    marker (use Curated to return).
- **App density** — Default (340 dpi), 280, 300, 320, 360; SystemUI always stays at native 340 dpi.
- **Navigation & system** — gesture navigation / buttons, taskbar off / on.

### Keys
- **Keyboard Guard**:
  - displays `WRITE_SECURE_SETTINGS` permission, service state, physical keyboard state and IMEs;
  - **Grant permissions via Shizuku** grants `WRITE_SECURE_SETTINGS`, notification permission and
    battery whitelist without ADB commands;
  - Start/Stop Guard and Sync Now;
  - automatically hides Gboard + Google voice typing while a Bluetooth/USB keyboard is connected and
    restores them when it disconnects.
- **Rotation mode**:
  - **Keyboard** (default) — Cmd/Meta + 1/2/3/4 = 0°/90°/180°/270°; volume keys stay stock.
  - **Volume** — long-press Volume Up (~0.6 s) = +90°, long-press Volume Down (~0.6 s) = −90°;
    a short tap does nothing. The built-in volume-key input devices are grabbed while this mode is
    active (keyboard/typing devices are never grabbed).
  - **Auto-rotate** — follows the device's physical orientation using a foreground orientation
    service with a short debounce (~0.65 s); keyboard and volume hotkeys are off in this mode.
    When the phone is lying nearly flat, rotation is held steady instead of spinning.
  - Mode is saved in `/data/local/tmp/coverhack/rotation_hotkeys.conf` (`keyboard`, `volume`, or `auto`).
- **Samsung Keyboard** — optional disable/enable buttons for physical-keyboard use.

### Log
- Tail of `/data/local/tmp/coverhack/daemon.log` with a Refresh button.

### Quick Actions widget (native cover screen widget)
- Native Android app widget registered for Samsung's Flex Window using both the standard
  `android.appwidget.provider` metadata and `com.samsung.android.appwidget.provider`
  (`display="sub_screen"`, `widgetCategory="home_screen|keyguard"`).
- One-tap buttons: **Recents**, selected cover launcher, **Quick panel**
  (opens Samsung's native cover quick settings/status panel via `cmd statusbar expand-settings`),
  cover rotation **0° / 90° / 180° / 270°**, and **Open app**.
- Enable it on the cover screen via **Settings → Cover screen → Widgets → CoverHack Quick Actions**
  (or the cover home widget picker). It calls `coverhackd`'s control socket directly, so it works
  whenever the daemon is running. Changing the launcher in the app updates the widget label
  automatically.

### Launcher Trigger widget (automatic launcher trigger)
- A second native cover-screen widget, **CoverHack Launcher Trigger**. Simply swiping to this widget
  page automatically opens the selected cover launcher (whatever the user picked; or the current
  default HOME launcher if none was picked yet). Tapping the page does the same as a fallback.
- Visibility is detected through Samsung's cover widget host:
  - `AppWidgetManager.updateAppWidgetOptions(..., {"visible": true/false})` (used by the current
    `SubLauncherWidget` carousel), handled in `onAppWidgetOptionsChanged`;
  - `com.samsung.android.sdk.subscreen.widget.action.VISIBILITY_CHANGED` broadcast
    (`support_visibility_callback=true`) as a fallback for the other cover home path.
- Add it from the cover widget picker like the Quick Actions widget. It uses the same Flex Window
  metadata and `coverhackd` control socket.

---

## Requirements

### Phone
- Samsung Galaxy Z Flip 6 (SM-F741U, `b6qsqw`), Android 14 / One UI 6.1.1 (build tested:
  `F741USQS2AXKF`), bootloader locked, not rooted.
- USB or wireless ADB only for the first Shizuku setup (or to sideload the APK).
- **Shizuku** (free, no root) installed and started.
- Good Lock **MultiStar** installed and opened once if using the cover allow list / MultiStar widget.
- Optional: **Niagara Launcher** (`bitpit.launcher`) as default HOME, Lawnchair, a Bluetooth/USB
  keyboard, Gboard as fallback IME.

### Build machine
- Android SDK command-line tools with:
  - a platform (`platforms/android-35` or newer; local build tested with `android-37.0`),
  - `aapt2`, `aidl`, `d8`, `zipalign`, `apksigner` in `build-tools`,
  - platform-tools (`adb`) for installing/testing.
- JDK with `javac` (Java 11 target) and `keytool`.
- Android NDK r28 only if rebuilding `coverhackd` from C (`legacy/daemon/coverhackd.c`).
- No Gradle required.

---

## Installation & setup

### 1. Get the APK
Download `CoverHack.apk` from the latest [GitHub Release](../../releases/latest), or build it
yourself (see [Build](#build-from-source)).

```powershell
adb install -r CoverHack.apk
```

### 2. Install and start Shizuku
Install [Shizuku](https://shizuku.rikka.app/) on the phone and start it:

- **On-device (Android 11+):** Shizuku → **Start via Wireless debugging** (pairing once; tap Start
  again after each reboot).
- **From a PC over ADB** (no pairing code/notification panel needed):
  ```powershell
  adb shell 'apk=$(pm path moe.shizuku.privileged.api | sed "s/^package://"); "${apk%/base.apk}/lib/arm64/libshizuku.so"'
  ```
  This starts the Shizuku server directly as `shell` (useful when the cover screen cannot open the
  notification panel to enter a pairing code).

### 3. First run of CoverHack
Open **CoverHack** (on the inner screen if the app is not yet allowed on the cover display):

1. Tap the **Shizuku** chip / banner button and grant Shizuku permission.
2. With permission granted, CoverHack deploys `coverhackd` and scripts to
   `/data/local/tmp/coverhack/` and auto-starts the daemon (if auto-start is enabled).
3. Open the **Cover** tab and tap **Curated** to allow apps (includes `com.ferreirapablo.coverhack`).
4. Optionally pick a different **Cover launcher** (Cover tab → **Choose launcher**); any installed
   HOME launcher works, and without a saved choice CoverHack follows the system default HOME.
5. Open the **Keys** tab:
   - tap **Grant permissions via Shizuku**,
   - tap **Start Guard** if needed,
   - choose **Rotation hotkeys** (Keyboard or Volume keys).

### After a reboot
Non-root Shizuku stops on reboot. Start Shizuku again (on-device via Wireless debugging, or with
the ADB command above), then open CoverHack — Keyboard Guard/auto-start bring the daemon back
automatically. No PC is required for normal use.

---

## Usage cheat sheet

### In the app
| Tab | What you can do |
|---|---|
| **Home** | Check daemon status, Start/Restart/Stop, open Recents/Launcher, rotate cover, toggle automation |
| **Cover** | Choose cover launcher, allow list (Curated/Add/Remove/Full), app density, gesture/buttons, taskbar |
| **Keys** | Keyboard Guard permissions/Start/Stop/Sync, rotation hotkeys (Keyboard vs Volume), Samsung Keyboard toggle |
| **Log** | Read the daemon log |

### Physical controls
- **Keyboard mode:** Cmd/Meta + 1/2/3/4 → cover rotation 0°/90°/180°/270°.
- **Volume mode:** long-press Volume Up (~0.6 s) → +90°, long-press Volume Down (~0.6 s) → −90°; a short tap is ignored.
- **Auto-rotate mode:** rotate the phone to the desired orientation and hold it briefly; the cover display follows automatically.
- **Cover touchscreen:** swipe up & hold (from the bottom gesture zone ~0.33 s) → Recents on display 1.

### On-device files (`/data/local/tmp/coverhack/`)
| File | Purpose |
|---|---|
| `coverhackd` | static ARM64 daemon binary |
| `start.sh`, `stop.sh`, `ctl.sh`, `coverhack.sh` | daemon lifecycle / control helpers |
| `launcher.conf` | selected cover launcher component (`pkg/activity`) |
| `rotation_hotkeys.conf` | `keyboard`, `volume`, or `auto` |
| `app_density.txt` | chosen cover app density (if non-default) |
| `multistar_list.txt`, `multistar_policy.txt` | generated MultiStar allow list and rendering policy |
| `auto_home_off`, `recents_off`, `full_allow_list` | optional marker files |
| `daemon.log` | daemon log |

### Daemon control socket (`127.0.0.1:47111`)
Line commands: `ping`, `status`, `recents`, `recents on|off`, `launcher`,
`launcher get`, `launcher set <pkg/activity>`, `auto_home on|off` (alias `niagara on|off`),
`rotation_hotkeys keyboard|volume|auto`, `rotate [0-3]`, `rotate_cw`, `rotate_ccw`, `reset`,
`nav gesture`, `nav buttons`, `stop`.

---

## Build from source

The repository root **is** the Android app project. Old PC scripts and the daemon source live under
`legacy/`; the build copies `legacy/daemon/` assets into the APK, keeping one source of truth.

### Windows (PowerShell)
```powershell
.\build.ps1
# optional custom SDK:
.\build.ps1 -AndroidSdk "C:\Users\you\AppData\Local\Android\Sdk"
# output: .\CoverHack.apk
```

### Linux / macOS / Git Bash / CI
```sh
bash build.sh
# output: ./CoverHack.apk
# set ANDROID_SDK or ANDROID_SDK_ROOT/ANDROID_HOME if not auto-detected
```

### Signing
By default the build creates/uses a local `debug.keystore` and produces a debug-signed APK. To sign
with your own key, set environment variables (both build scripts support them):

| Variable | Default |
|---|---|
| `COVERHACK_KEYSTORE` | `debug.keystore` |
| `COVERHACK_KEYSTORE_PASS` | `android` |
| `COVERHACK_KEY_ALIAS` | `androiddebugkey` |
| `COVERHACK_KEY_PASS` | value of `COVERHACK_KEYSTORE_PASS` |

### Rebuilding the daemon (optional)
Requires Android NDK (tested with r28):
```powershell
cd legacy\daemon
& "$env:ANDROID_SDK_ROOT\ndk\28.0.13004108\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android21-clang.cmd" `
  -O2 -static -Wall -Wextra -o coverhackd coverhackd.c
```
On Linux/macOS use `$ANDROID_NDK/toolchains/llvm/prebuilt/<host>/bin/aarch64-linux-android21-clang` with the same flags.

---

## How it works

- **Shizuku UserService** (`UserService.java`) runs in a separate process with Shizuku's identity
  (uid 2000 `shell` when Shizuku is started via ADB/wireless debugging). It exposes:
  - `exec(String)` — run a shell command and return combined output;
  - `writeFile(path, bytes, append)` — write files only under `/data/local/tmp/coverhack/`.
- The app streams the bundled `coverhackd` and helper scripts from APK assets in chunks to
  `/data/local/tmp/coverhack/` via that service, then runs `start.sh`.
- `CoverHackOps.java` ports the device-side logic from the legacy `coverhack.ps1`, including
  MultiStar's AES-CBC package-name encryption for `multistar_cover_widget_policy_list`.
- `DaemonClient` talks to `coverhackd` on `127.0.0.1:47111`.
- `coverhackd.c` passively reads `/dev/input` for the lid, cover touchscreen and physical keyboards;
  in volume-hotkey mode it grabs only the built-in volume-key devices; it launches the selected
  launcher on display 1 after the unlocked cover home gains focus and restores the MultiStar policy
  list when MultiStar overwrites it.
- `ImeGuardService` is the integrated Keyboard Guard foreground service; `BootReceiver` restarts it
  after boot when enabled and permitted.
- `AutoStart` watches Shizuku state and starts `coverhackd` when Shizuku/permission are ready.
- Installed launchers are listed with `cmd package query-activities ... HOME` through Shizuku and
  labels are resolved with `PackageManager`.

### Android permissions
| Permission | Why |
|---|---|
| `WRITE_SECURE_SETTINGS` | Keyboard Guard IME toggling and secure cover settings (granted via Shizuku/ADB) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keyboard Guard foreground service |
| `POST_NOTIFICATIONS` | Keyboard Guard status notification |
| `RECEIVE_BOOT_COMPLETED` | Restart Keyboard Guard after reboot |
| `INTERNET` | communicate with `127.0.0.1:47111` control socket |
| `moe.shizuku.manager.permission.API_V23` | Shizuku provider access |

---

## CI & releases

`.github/workflows/build.yml` runs on pushes, pull requests, manual dispatch and version tags:

- installs JDK and Android SDK platform/build-tools;
- runs `bash build.sh` (which bundles `legacy/daemon/` into the APK);
- uploads `CoverHack.apk` as a workflow artifact;
- for `v*` tags, creates/updates a GitHub Release and attaches `CoverHack.apk`.

Optional release-signing secrets (if unset the workflow falls back to a debug-signed APK):
`COVERHACK_KEYSTORE_BASE64`, `COVERHACK_KEYSTORE_PASS`, `COVERHACK_KEY_ALIAS`, `COVERHACK_KEY_PASS`.

Create a release locally:
```powershell
git tag v2.3.0
git push origin v2.3.0
```

---

## Legacy PC workflow (`legacy/`)

The old ADB/PowerShell setup is kept for recovery, development and users who prefer PC control. All
legacy files now live under `legacy/`:

```
legacy/
  README.md            original full Z Flip 6 guide, allow-list details and revert instructions
  coverhack.ps1        PC helper (start/stop/status/allow-*/launcher-set/rotation-hotkeys/…)
  coverhack.cmd        Windows wrapper: legacy\coverhack.cmd <command> [args]
  start-coverhack.cmd  Windows shortcut for start
  stop-coverhack.cmd   Windows shortcut for stop
  status-coverhack.cmd Windows shortcut for status
  daemon/              coverhackd.c, compiled coverhackd, helper scripts and allow-list text files
  keyboardguard/       old standalone Keyboard Guard app source (superseded by this app)
  tools/               Java binder helpers (ClCheck, PkgScan)
```

Windows examples:
```powershell
cd legacy
.\coverhack.cmd start
.\coverhack.cmd launcher-set ch.deletescape.lawnchair/.Launcher
.\coverhack.cmd rotation-hotkeys volume
.\coverhack.cmd status
```
Or run PowerShell directly: `.\legacy\coverhack.ps1 status`. See `legacy/README.md` for the complete
legacy guide, allow-list internals and revert procedures.

---

## Project layout

```
AndroidManifest.xml    Android app manifest (package com.ferreirapablo.coverhack)
aidl/                  ICoverHackService.aidl (Shizuku UserService interface)
src/                   Java sources (MainActivity, CoverHackOps, ShizukuClient, UserService,
                       ImeGuardService, AutoRotateService, QuickActionsWidgetProvider, …)
res/                   Material-style resources, icons and the cover-screen Quick Actions widget
res/layout/            widget_quick_actions.xml (RemoteViews layout)
res/xml/               appwidget + Samsung sub_screen widget provider metadata
libs/                  vendored Shizuku API 13.1.5 jar + MIT license
build.ps1 / build.sh   Gradle-less build scripts (aapt2 + aidl + javac + d8 + apksigner)
legacy/                old PC scripts, daemon source/binary and standalone Keyboard Guard
.github/workflows/     CI build + tag release workflow
docs/screenshots/      real Z Flip 6 cover-screen screenshots for this README
README.md              this guide
```

---

## Troubleshooting

- **“Shizuku off”** — start Shizuku again (after reboot it must be restarted unless rooted). On
  Android 11+ use Wireless debugging in Shizuku, or the ADB `libshizuku.so` command above.
- **Shizuku permission not granted** — tap the **Shizuku · grant** chip or banner **Grant** button
  and accept Shizuku's dialog.
- **Daemon offline / no gestures** — Home → **Start / Restart**; check the **Log** tab or
  `adb shell tail -n 50 /data/local/tmp/coverhack/daemon.log`.
- **Keyboard Guard not toggling IMEs** — Keys → **Grant permissions via Shizuku**, then Start Guard.
- **Cover launcher not showing** — make sure **Auto launcher** is on in Home, a launcher is chosen
  in Cover, and the daemon is running.
- **Volume keys don't rotate** — select **Volume** in Keys (keyboard mode leaves volume stock);
  in volume mode the built-in volume keys are grabbed by the daemon and require a ~0.6 s hold.
- **Auto-rotate not updating** — select **Auto-rotate** in Keys, make sure CoverHack can post
  notifications, and keep `coverhackd` running; orientation changes are debounced by ~0.65 s to avoid
  flicker.
- **Allow list broken / MultiStar crash** — Cover → **Curated** re-enables MultiStar with the safe
  curated list; avoid **Full mode** unless you need it.

## Disclaimer

Experimental community project, not affiliated with Samsung or RikkaApps/Shizuku. Tested only on
Galaxy Z Flip 6 (SM-F741U, Android 14 / One UI 6.1.1, build `F741USQS2AXKF`). Changing system
settings and disabling packages can leave the cover screen unstable if used incorrectly; back up
settings first (see `legacy/README.md`) and use at your own risk.
