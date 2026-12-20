# CoverHack — full cover-screen usability for the Galaxy Z Flip 6

> [!NOTE]
> **Legacy PC workflow.** The main project is now the CoverHack Android app at the repository root
> (`../README.md`). These PC-side scripts, the daemon sources and old Keyboard Guard app now live in
> `legacy/`. Run the helper from this folder (`legacy\coverhack.cmd <cmd>` or
> `.\coverhack.ps1 <cmd>`); the on-device daemon files remain in `legacy/daemon/`.

> [!WARNING]
> **Experimental — run this at your own risk.** Everything in this repo has been tested only on a
> **Samsung Galaxy Z Flip 6 (SM-F741U, `b6qsqw`)** running Android 14 / One UI 6.1.1 (build
> `F741USQS2AXKF`), bootloader locked and not rooted. It is not affiliated with Samsung, and it may
> not work on other models, firmware or One UI versions. These scripts change system settings,
> disable packages, restart SystemUI/launchers and can leave the cover screen black or unstable if
> your device differs or you run the wrong command (especially `allow-all-apps`). Read the scripts,
> back up your settings first (see [Full setup from scratch](#full-setup-from-scratch)), and be
> careful with what you run.

Target device: **Samsung Galaxy Z Flip 6 (SM-F741U, `b6qsqw`)**, Android 14 / One UI 6.1.1
(build `F741USQS2AXKF`), bootloader locked, not rooted, connected via ADB (USB or wireless
debugging).

Goal: use the phone entirely from the **cover screen (FlexWindow, display 1, 748×720 @ 340 dpi)**
without unfolding it: recents / task switching, rotating the cover display, launching apps, etc.

Everything here works with plain **ADB shell (uid 2000)** — no root, no Shizuku, no paid apps
(Good Lock MultiStar and the optional third-party launchers are free apps installed on the phone).

---

## What works now

| Feature | How |
|---|---|
| **Recents / Task Manager on cover screen** | **Swipe up from the bottom of the cover touchscreen and hold ~0.5 s** → Samsung's Task Manager opens on display 1. Confirm with “Cerrar todo”, tap a card to switch apps, tap the app icons at the bottom, search. Disable/enable the daemon gesture trigger with `.\coverhack.ps1 recents-trigger off\|on` (aliases `.\coverhack.ps1 recents off\|on`; off creates `/data/local/tmp/coverhack/recents_off`, persisted across daemon restarts; `ctl.sh recents on\|off` works too). `.\coverhack.ps1 recents` still opens Recents manually even while the trigger is off. |
| **Rotate cover display (configurable hotkeys)** | Choose the rotation mode in the CoverHack app (Keys tab) or with `.\coverhack.ps1 rotation-hotkeys keyboard\|volume\|auto`. **Keyboard mode (default):** with a Bluetooth/USB keyboard connected, hold **Cmd/Meta** and press **Cmd+1 = 0°**, **Cmd+2 = 90°**, **Cmd+3 = 180°**, **Cmd+4 = 270°**; keyboard is read passively, typing unaffected. **Volume mode:** **long-press Volume Up (~0.6 s) = +90°**, **long-press Volume Down (~0.6 s) = -90°** (short tap ignored; built-in volume-key input devices are grabbed for rotation). **Auto-rotate mode:** the CoverHack app's orientation-sensor foreground service rotates the display based on device orientation (hotkeys off). All work on home/lock screen and inside apps. |
| **Reset rotation to normal** | **Cmd+1** on the physical keyboard (or `.\coverhack.ps1 reset` / `ctl.sh reset`). |
| **Volume keys** | Stock system volume keys in keyboard rotation-hotkey mode (default). In **volume** hotkey mode they are grabbed and rotate the cover display on a long press (hold Volume Up ~0.6 s = +90°, hold Volume Down ~0.6 s = -90°; short tap ignored); switch modes in the CoverHack app Keys tab or `rotation-hotkeys keyboard\|volume\|auto` (auto is driven by the app service). |
| **Native gesture navigation on cover screen** | `.\coverhack.ps1 nav-gesture` (or daemon `ctl.sh nav gesture`) enables the system gesture overlay: **swipe up = Home**, **edge swipe = Back**, **swipe up & hold = Recents** (daemon touch gesture). Switches navigation style globally (inner screen becomes gesture too); `nav-buttons` restores stock buttons. |
| **No One UI taskbar dock** | Gesture mode makes One UI Home show its 168 px Taskbar dock (apps + nav buttons) at the bottom of the cover screen. `.\coverhack.ps1 taskbar-off` sets `global task_bar=0` and restarts the launcher (already applied; `taskbar-on` restores it). Gestures keep working without the dock. |
| **Selectable cover launcher (default Niagara)** | `coverhackd` watches `logcat -b events` for the unlocked cover home gaining focus (`input_focus: Focus entering ... SubLauncherWindow`) and launches the selected launcher on display 1 - default **Niagara** (`bitpit.launcher/.ui.HomeActivity`). Pick another installed HOME launcher in the CoverHack app (Cover tab -> **Choose launcher**) or with `.\coverhack.ps1 launcher-set <pkg/activity>`; saved in `/data/local/tmp/coverhack/launcher.conf`. Auto-open is default on; `.\coverhack.ps1 auto-launcher on|off` (alias `niagara on|off`). `.\coverhack.ps1 launcher` opens the selected launcher on demand. |
| **Curated cover allow list (bypasses "Open phone to continue", keeps MultiStar working)** | `.\coverhack.ps1 allow-curated` (current default) allows **72 launchable apps + 108 important extras** = **180 packages** (`daemon/allow_extra.txt`: Dressroom/Color palette, Galaxy Themes, AOD, dynamic lock, wallpapers, sound pickers, Device care, Routines, permission controller, package installer, share sheet, Settings intelligence, SystemUI, GMS, …; `daemon/allow_exclude.txt` keeps out the default HOME role launcher `bitpit.launcher` — see the HOME-launch crash note below; Samsung One UI Launcher `com.sec.android.app.launcher` stays IN for the cover Recents panel). `system_server` consults this list in `isPackageEnabledForCoverLauncher`, so the `Launching from CoverLauncher is blocked, ask to open phone` gate and the “Open phone to continue.” popup are bypassed for everything in it (including Color palette / theme settings and the Home gesture, which launches `com.android.systemui/.subscreen.SubHomeActivity`). 180 entries stay below MultiStar's 288-icon RemoteViews bitmap limit (~10.4 MB of 16.6 MB), so **MultiStar stays enabled** and its cover widget works. For each allowed package `allow-*` also writes a rendering policy (`-1,1` native or `<density>,1` from `app-density`) into `Settings.Secure multistar_cover_widget_policy_list`; without it `system_server` renders newly launched allow-listed apps (including SystemUI's cover home/CoverBouncer, which breaks pattern unlock) in the “large cover screen” compat sandbox at 0.5833× (1282×1234 @480 dpi virtual canvas → looks tiny). MultiStar's plugin overwrites that policy list with 8 hardcoded entries on every SystemUI start, so `coverhackd` restores it and re-applies the home policy (see below). Add/remove on demand: `.\coverhack.ps1 allow-add <pkg>...`, `allow-remove <pkg>...`, `allow-list`. Full mode is still available via `.\coverhack.ps1 allow-all-apps` (all installed except the excluded launchers; disables + guards MultiStar; note it also writes the policy list). |
| **Smaller UI / more content on cover apps (sharp)** | `.\coverhack.ps1 app-density 280` sets a **lower** per-app density (`<pkg>,280,1` in `multistar_cover_widget_policy_list`, stored in `daemon/app_density.txt`): since px = dp × dpi/160, lower dpi means each dp is fewer pixels → smaller elements and more content fits. Apps render **1:1 at the native 748×720 pixels**, so text/icons stay sharp (no 0.5833× bitmap downscale). SystemUI cover home/lock screen is always kept at native 340 dpi. `app-density default` restores 340 dpi. Note: higher than 340 dpi does the opposite (bigger UI). Currently applied: **280 dpi** (Settings title ~129×47 px vs ~155×56 px at 340; “Connected devices” row now fits on screen). Reopen already-running apps to apply. |
| **Normal launcher on cover screen** | **Lawnchair** (`ch.deletescape.lawnchair`, installed, also usable via `launch ch.deletescape.lawnchair/.Launcher`) was the first third-party launcher tested on display 1; **Niagara** is now installed, holds the default HOME role, and is auto-shown as the cover home (above). Samsung's own One UI Home hides itself on display 1. |
| **Physical keyboards (no Samsung Keyboard)** | `adb shell pm disable-user --user 0 com.samsung.android.honeyboard` or `.\coverhack.ps1 keyboard-off` — disables Samsung Keyboard so a Bluetooth/USB keyboard works cleanly; Gboard remains as on-screen fallback. Undo with `keyboard-on`. See [Physical keyboards & Samsung Keyboard](#physical-keyboards--samsung-keyboard). |
| **Keyboard Guard app (auto-hide soft keyboards with physical keyboard)** | Integrated into the CoverHack companion app (repository root, `com.ferreirapablo.coverhack`); standalone source remains in `keyboardguard/` (`com.opencode.imeguard`). A foreground service disables Gboard + Google voice typing while a Bluetooth/USB keyboard is connected, and restores them (Gboard default) when it disconnects. Both packages are included in `daemon/allow_extra.txt` so they are allowed on the cover screen. See [CoverHack companion app](#coverhack-companion-app-integrated-shizuku). |
| **Home / Back buttons (stock mode)** | Native Samsung cover nav bar (bottom 66 px, 3-button mode): **Home** at x≈100–140, **Back** at x≈220–260 (y≈688 in 748×720 space). The cover bar intentionally has no Recents button — that's what the hack adds. |
| **App launcher (stock)** | Good Lock **MultiStar** is enabled again with the curated 180-package list (well under its 288-icon widget limit), so its cover launcher widget works. Samsung's native “Apps allowed on cover screen” picker only accepts pre-approved initial-list packages (0 available on this phone), so it stays empty. Use Niagara (auto cover home), MultiStar's widget, or `.\coverhack.ps1 launch pkg/act`. |
| **Launch any app on the cover screen from PC** | `.\coverhack.ps1 launch com.android.chrome/com.google.android.apps.chrome.Main` (uses `am start --display 1`). |

Verified live on the device: swipe-up-and-hold touch gesture (daemon log showed raw touch →
recents at hold + refire), lid state tracking, recents opening on display 1, rotation from 0
through 3 via the control socket, physical keyboard auto-detection (`M4 Keyboard` →
`/dev/input/event11` detected as `kbd=1`), native cover gesture navigation (swipe-up Home,
edge-swipe Back, swipe-up-hold Recents), Lawnchair/Niagara launching and opening apps on
display 1, control socket, and the PowerShell helper.

---

## Quick start (PC → phone)

First-time setup (prerequisites, backups, MultiStar, launcher, allow list) is described step by step
in [Full setup from scratch](#full-setup-from-scratch) below. Once that is done:

```powershell
cd path\to\CoverHack
.\coverhack.ps1 start      # push daemon+scripts and start it (auto-picks your adb device)
.\coverhack.ps1 status
.\coverhack.ps1 log
.\coverhack.ps1 stop       # stop daemon -> keyboard/touch triggers disabled (volume keys are stock anyway)
```

`coverhack.ps1` auto-detects the connected device: with a single ADB device it uses that one, and
when several are attached it prefers a Z Flip 6 (`model:SM_F741U` / `product:b6qsqw`). Override with
`-Serial <id>` or `-Wireless <ip:port>`. If the phone is not connected, plug in USB (with USB
debugging accepted) or re-enable Wireless debugging and run `adb connect <phone-ip>:<port>`.

To avoid typing your device's serial or wireless address every time, create a local
`coverhack.local.ps1` next to `coverhack.ps1` (it is gitignored, so it never gets committed):

```powershell
# coverhack.local.ps1
$Serial = "adb-RXXXXXXXXXX-XXXXXX._adb-tls-connect._tcp"   # or your USB serial
$Wireless = "192.168.1.20:37000"                          # optional: wireless debugging ip:port
```

You can also set the `COVERHACK_SERIAL` / `COVERHACK_WIRELESS` environment variables instead.

### After a reboot

The daemon runs as the `shell` user and is not started by init (no root), so after every reboot
the phone returns to stock behaviour. Just run `.\coverhack.ps1 start` again (or `.\coverhack.ps1 install`
is not needed each time — `start` pushes files anyway). When USB is plugged in, standard ADB
authorization is enough; over Wi-Fi you need Wireless debugging enabled and the current port.

---

## Full setup from scratch

These are the complete steps to go from a stock, unrooted **Galaxy Z Flip 6** to the full
cover-screen setup. Read the warning at the top first — this is experimental and can break the
cover screen / SystemUI if something goes wrong.

### 1. Prerequisites

1. **PC tools:** Windows with PowerShell 5.1+, and **Android platform-tools (`adb`)** on your
   `PATH`. (The helper script is PowerShell/Windows; on other OSes you can adapt it or run the raw
   `adb shell` commands shown throughout this README.)
2. **Enable Developer options & USB debugging** on the phone (Settings → About phone → Software
   information → tap *Build number* 7 times; then Settings → Developer options → *USB debugging*).
   Connect via USB and accept the RSA authorization prompt. For wireless, enable **Wireless
   debugging** (Settings → Developer options) and connect with
   `adb connect <phone-ip>:<port>` — the port changes, check the Wireless debugging screen.
3. **Verify the connection:**

   ```powershell
   adb devices -l
   ```

4. **Install Good Lock + MultiStar** from the Galaxy Store on the phone, open MultiStar once and
   enable its cover-screen/launcher features. CoverHack edits MultiStar's settings to build the
   cover allow list; if the setting is missing, `allow-curated` refuses to run. Check with:

   ```powershell
   adb shell settings get secure multistar_setting_repository
   ```

   It must print a `/`-separated value (not `null` or empty). If it is empty, open MultiStar on the
   phone and revisit its cover launcher settings until it is created.
5. **(Optional but recommended) Install Niagara Launcher** (`bitpit.launcher`) from the Play Store
   and set it as the default Home app (Settings → Apps → Choose default apps → Home app). The
   daemon auto-opens Niagara on the unlocked cover home. If you prefer not to use it, run
   `.\coverhack.ps1 niagara off` after starting the daemon.
   **Important:** whatever launcher holds the default HOME role must be listed in
   `daemon/allow_exclude.txt` (Niagara `bitpit.launcher` is already there); otherwise HOME intents
   get redirected to the cover display and can hang SystemUI. See
   [Allowing all apps on the cover screen](#allowing-all-apps-on-the-cover-screen).
6. **(Optional)** Keep **Gboard** (or another non-Samsung keyboard) installed and set as the default
   IME before disabling Samsung Keyboard for physical keyboards.
7. **(Optional)** Lawnchair (`ch.deletescape.lawnchair`) can be installed from an APK with
   `adb install <lawnchair.apk>` and launched manually on the cover display.

### 2. Clone and back up

```powershell
git clone https://github.com/FerreiraPablo/CoverHack.git
cd CoverHack
New-Item -ItemType Directory -Force backup | Out-Null
adb shell settings list secure > backup\secure.txt
adb shell settings list global > backup\global.txt
adb shell settings list system > backup\system.txt
```

`backup/` is **gitignored**: it contains this device's personal settings dumps and the original
MultiStar values, so keep it local and never commit or share it. The first time you run
`allow-curated` or `allow-all-apps`, `coverhack.ps1` also saves
`backup/multistar_setting_repository_orig.txt` and
`backup/multistar_cover_widget_policy_list_orig.txt` automatically (only if they do not already
exist). Keep those files — they are what the revert procedure restores.

### 3. Push and start the daemon

```powershell
.\coverhack.ps1 start
.\coverhack.ps1 status
```

`start` pushes `coverhackd` + helper scripts to `/data/local/tmp/coverhack/` on the phone and
launches the daemon as the `shell` user (uid 2000). It detaches from `adb`, so it survives unplugging
USB, but it does **not** start on boot — run `.\coverhack.ps1 start` after every reboot.

### 4. Allow apps on the cover screen

```powershell
.\coverhack.ps1 allow-curated      # launchable apps + curated extras (well under MultiStar's 288-icon limit)
.\coverhack.ps1 app-density 280    # optional: smaller, sharp UI on the cover screen (default/stock = 340 dpi)
```

- `allow-curated` rebuilds the list from the packages currently installed on the phone, so re-run it
  after installing new apps. Check with `.\coverhack.ps1 allow-list`.
- Add/remove individual packages with `.\coverhack.ps1 allow-add <pkg>` /
  `.\coverhack.ps1 allow-remove <pkg>`.
- `allow-all-apps` is an optional fallback that allows everything, but it exceeds MultiStar's icon
  budget and therefore disables MultiStar; stay with `allow-curated` unless you need it.
- Reopen already-running cover apps (or swipe them away in Recents) after changing density.

### 5. Navigation, launcher and keyboard

```powershell
.\coverhack.ps1 nav-gesture        # native gesture navigation (both displays; global)
.\coverhack.ps1 taskbar-off        # remove One UI Taskbar dock in gesture mode
.\coverhack.ps1 niagara on         # auto-open Niagara on the unlocked cover home (default on)
.\coverhack.ps1 keyboard-off       # optional: disable Samsung Keyboard for Bluetooth/USB keyboards
```

### 6. Test it folded

- **Swipe up & hold** on the cover touchscreen → Samsung Task Manager / Recents on display 1
  (toggle the gesture with `.\coverhack.ps1 recents-trigger off|on`; manual `.\coverhack.ps1 recents` still works).
- **Swipe up** → Home, **edge swipe** → Back (in gesture mode).
- With a Bluetooth/USB keyboard: **Cmd/Meta + 1/2/3/4** → rotate the cover display 0°/90°/180°/270°.
- Manual controls: `.\coverhack.ps1 recents`, `launcher`, `launch <pkg>/<activity>`, `rotate [0-3]`,
  `reset`; diagnostics: `.\coverhack.ps1 status`, `.\coverhack.ps1 log`.

### 7. Rebuilding the daemon (optional)

Most users do not need this — the compiled binary `daemon/coverhackd` is included. To rebuild it
from `daemon/coverhackd.c` you need the Android NDK (tested with NDK r28):

```powershell
cd daemon
& "<ANDROID_SDK>\ndk\<version>\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android21-clang.cmd" `
  -O2 -static -Wall -Wextra -o coverhackd coverhackd.c
```

The binder inspection helpers in `tools/` (`ClCheck.java`, `PkgScan.java`) can be compiled to DEX
with `javac` + `d8` and run on-device with `app_process` if you want to verify the allow list.

---

## Native navigation modes & a normal launcher on the cover screen

How Samsung's cover nav bar actually works (from SystemUI in this build):

- Button mode layout is `config_navBarB5CoverLayout = "space,home,gap,back,space;;"` and the
  layout provider is `CoverLayoutProviderImpl`, so the cover nav bar only has **Home** and **Back**.
  Its `recent` token exists in `NavigationBarInflaterView`, but the Recents-button click path
  (`NavigationBar` → `CommandQueue.toggleRecentApps` → `Recents.toggleRecentApps`) sends
  `IOverviewProxy.onOverviewToggle()` to the default-display launcher overview (display 0), so a
  native 3-button **Recents** soft key on the cover screen is not available without modifying SystemUI.
- Navigation mode is controlled by an overlay in category `com.android.internal.navigation_bar_mode`
  on target `android` (the `navigation_mode` setting alone is ignored). Enabling
  `com.android.internal.systemui.navbar.gestural` switches the whole device (both displays) to
  gesture navigation and SystemUI writes `navigation_mode=2` itself. On the cover screen:
  - **swipe up from bottom** → Home (One UI Home's `ExtraDisplayInputHandler` handles the cover
    display's gesture monitor; `SubHomeActivity` is launched with display 1)
  - **swipe from left/right edge** → Back (`EdgeBackGestureHandler`)
  - **swipe up and hold** → Recents: Samsung's cover gesture handler only goes Home, so
    `coverhackd` watches the raw touchscreen (`/dev/input/event8`, `sec_touchscreen2`, multi-touch
    protocol B) and detects a single-finger swipe up from the bottom 52 px held ≥330 ms; it opens
    `RecentsActivity --display 1` during the hold and conditionally re-opens it ~0.45 s after
    release only if the cover home screen won the transition race. Toggle this daemon trigger with
    `.\coverhack.ps1 recents-trigger off|on` (`ctl.sh recents off|on`; marker
    `/data/local/tmp/coverhack/recents_off` persists across daemon restarts). When off, swipe-up-hold
    is logged as ignored and no Recents refire is scheduled; manual `.\coverhack.ps1 recents` still works.
  - In gesture mode the cover nav bar still exposes a small visible Back button plus the home
    handle/hints (`config_navBarB5CoverGestureLayout` / `...LayoutHandle` resources).
  - The overlay is persisted by Android across reboots; toggle with
    `.\coverhack.ps1 nav-gesture` / `.\coverhack.ps1 nav-buttons` (inner display changes too).
  - Gesture navigation was tested working on the cover screen (Home, Back, and hold-for-Recents).
  - **Taskbar dock in gesture mode:** enabling gesture navigation makes One UI Home show its
    Taskbar dock (`TaskbarWindow`, owned by `com.sec.android.app.launcher`, 748×168 px at the bottom
    with recent apps, suggested apps and nav buttons). It is controlled by the global setting
    `task_bar` (default in SystemUI `SettingsHelper` is 1). Fix applied:
    `settings put global task_bar 0; am force-stop com.sec.android.app.launcher` — i.e.
    `.\coverhack.ps1 taskbar-off`. Verified: dock gone, gesture Home/Back/Recents still work.
    `.\coverhack.ps1 taskbar-on` restores the dock. The `task_bar=0` setting persists across reboots.
- Normal launcher:
  - Samsung **One UI Home** (`com.sec.android.app.launcher/.activities.LauncherActivity`) starts a
    task on display 1 but immediately hides itself / falls back to `SubHomeActivity` (its window
    becomes GONE and focus returns to the cover home).
  - Third-party launchers run as normal activities on display 1. **Lawnchair**
    (`ch.deletescape.lawnchair`, installed via `adb install`) was tested first; **Niagara Launcher**
    (`bitpit.launcher` 1.16.41, installed 2026-12-16) now holds the default HOME role on the phone.
  - **Why Niagara isn't automatically the cover home by the OS:** Android resolves the home of a
    secondary display via `resolveSecondaryHomeActivity()`: it looks for a `CATEGORY_SECONDARY_HOME`
    activity in the same package as the primary home, then falls back to `config_secondaryHomePackage`
    (`com.android.systemui`). Niagara declares only `HOME`, and SystemUI's `SubHomeActivity`
    (plus `CoverHomeActivity`) are the only `SECONDARY_HOME` activities, so display 1 keeps
    `SubHomeActivity` as its system home; changing the HOME role only affects the primary display.
  - **What we do instead:** `coverhackd` starts a child `logcat -b events -v brief -T 1` watcher.
    When a line contains `input_focus` + `Focus entering` + `SubLauncherWindow` / `SubHomeActivity`
    (the cover home panel gains focus — on unlock and whenever Home is pressed), it debounces
    ~600 ms and launches a small shell retry loop: while `mCurrentFocus` is still
    `SubLauncherWindow`/`SubHomeActivity` (checked with `dumpsys window`), it polls
    `dumpsys trust` for `deviceLocked=0` (up to 8 × 0.25 s) and only then runs
    `am start --display 1 -n bitpit.launcher/.ui.HomeActivity`. The cover home can also gain focus
    on the **lock screen** (e.g. while swiping up to the bouncer), so the `deviceLocked=0` check is
    essential: an earlier version without it launched Niagara over the lock screen and could leave
    the cover display black. While Niagara is in front the focus check is false, so it doesn't loop.
    Expect a brief flash of Samsung's cover home before Niagara appears. Toggle with
    `.\coverhack.ps1 niagara off|on` (`ctl.sh niagara off` creates
    `/data/local/tmp/coverhack/niagara_off`, which persists across daemon restarts).
  - Lawnchair can still be opened manually with
    `am start --display 1 -n ch.deletescape.lawnchair/.Launcher` or uninstalled with
    `adb uninstall ch.deletescape.lawnchair`.

---

## Allowing all apps on the cover screen

How the allow list works in this build (`services.jar`):

- `CoverLauncherPropertyController.isPackageEnabledForCoverLauncher(pkg, userId)` returns true if
  any of these holds:
  1. `ENABLED_REASON_LIST`: `Settings.System large_cover_screen_apps == 1` and the package is in the
     native ATMS allow list (`setCoverLauncherPackageEnabled`). That API rejects packages outside
     the preloaded initial list (`isPackageEnabledInInitialList`), and on this phone
     `getCoverLauncherAvailableAppList(0)` is empty — so this list cannot be filled with all apps.
  2. `ENABLED_REASON_METADATA_POLICY_APP`: app manifest metadata (not modifiable without re-signing).
  3. `ENABLED_REASON_MULTISTAR`: package is in the MultiStar cover app list that `system_server`
     parses from `Settings.Secure multistar_setting_repository` (new format: `/`-separated fields,
     0-indexed field 25 is `pkg,userId;pkg,userId;...`; field 20 is the legacy `pkg;pkg;...` list;
     `Settings.System large_cover_screen_apps` must be 1, which it is).
- `ActivityStarter.shouldLaunchingForCoverLauncherDelayed()` blocks launches on display 1 when the
  target package is not enabled for the cover launcher: result code 102, log line
  `Launching from CoverLauncher is blocked, ask to open phone. Package=<pkg>`. AODService then shows
  the cover popup **“Open phone to continue.”** (`SubLauncherPopup` /
  `requestOpenAppPopup`, layout `sub_home_bio_popup` with `open_phone_animation`). This is the
  generic “open the inner screen” gate used by Settings pages and other apps on the cover display.

What was applied:

- First pass added the 72 packages that have launcher activities; that fixed ordinary apps but not
  system components without a launcher icon. For example, in Settings → Wallpaper and style →
  **Color palette**, Dressroom launches
  `com.samsung.android.app.dressroom/.presentation.colortheme.ColorThemeSettingActivity`
  (`action com.samsung.intent.action.COLOR_THEME_SETTINGS`) and got blocked because
  `com.samsung.android.app.dressroom` has no launcher activity, so the “Open phone to continue.”
  popup appeared. The same applies to any other package not in the list (theme store, AOD, etc.).
- The allow list lives in both field 20 (`pkg;pkg;...`) and field 25 (`pkg,0;pkg,0;...`) of
  `Settings.Secure multistar_setting_repository`, preserving all other fields (games list etc.).
  `system_server`'s `SettingsObserver` calls `updateMultiStarAppList()` and picks changes up
  immediately, so `isPackageEnabledForCoverLauncher(pkg, 0)` becomes true for every listed package
  and `shouldLaunchingForCoverLauncherDelayed()` no longer blocks it — bypassing the “open phone”
  restriction for those packages (including Color palette / theme settings when Dressroom is in
  the list). The list is now **curated** (see below) rather than all 538 packages; the initial
  full-list experiment is what uncovered the MultiStar widget icon limit.
- **MultiStar widget side effect and the icon limit:** MultiStar's own cover widget
  (`AppsLauncherWidgetProvider`) reads the same list from its preference field 25 and builds one
  120×120 icon bitmap per entry (57,600 bytes each) into a RemoteViews grid. RemoteViews caps widget
  bitmap memory at 16,588,800 bytes = **288 icons**, so with 538 entries it threw
  `IllegalArgumentException: RemoteViews for widget update exceeds maximum bitmap memory usage
  (used: 30988800, max: 16588800)` and crash-looped (for a while the cover screen went black /
  unstable). Shell cannot disable just the widget provider component
  (`SecurityException: Shell cannot change component state ... AppsLauncherWidgetProvider`), so:
  - **Curated mode (current, default):** `allow-curated` allows 72 launchable apps (all launchable
    activities minus `bitpit.launcher` from `daemon/allow_exclude.txt`) plus 108 important
    non-launcher extras listed in `daemon/allow_extra.txt` (Dressroom/Color palette, Galaxy
    Themes, AOD, dynamic lock, live wallpaper picker/cropper, AI wallpapers, photo picker, sound and
    secsound pickers, ShareLive, Smart Capture, Device care (`lool`), Smart Suggestions, Modes and
    routines, Reminder, SmartThings, Task edge, Blue light filter, video call effects, multi-sound,
    telephony UI/SIM, Settings intelligence, SystemUI + accessibility, permission controller, package
    installer, share sheet (`intentresolver`), GMS, Samsung account sign-in, etc.).
    Total **180 entries** → 180 × 57,600 = **10,368,000 bytes** (< 16,588,800), so MultiStar is
    re-enabled (`pm enable --user 0 com.samsung.android.multistar`) and its cover widget renders the
    180 icons without crashing (verified: no FATAL/RemoteViews error, MultiStar process stays up).
    **Excluded default HOME launcher (important):** `daemon/allow_exclude.txt` keeps
    `bitpit.launcher` (Niagara, which holds the default HOME role) out of the allow list. If an
    implicit HOME intent resolves to a cover-launcher-enabled launcher,
    `CoverLauncherTaskUtils.modifyDisplayTargetForCoverLauncherIfNeeded()` redirects the HOME launch
    from display 0 to display 1; `ActivityStarter.canStartHomeOnDisplayArea()` then rejects it
    because Niagara's HomeActivity has `launchMode=singleTask`
    (`Cannot launch home on display area DefaultTaskDisplayArea_d1`, `START_CANCELED`). That caused:
    (a) One UI Launcher `RecentsActivity` crashing in `startCloseRecents()` with
    `Activity could not be started for Intent MAIN/HOME` → black screen, and (b) `system_server`
    spinning on `startHomeActivity ... result=-96` for display 0 → hang/SystemUI crash. With
    `bitpit.launcher` excluded, HOME intents start normally on display 0 and the loop/crash stops.
    `coverhackd` still opens Niagara on display 1 with explicit
    `am start --display 1 -n bitpit.launcher/.ui.HomeActivity` (shell uid 2000 and
    `com.android.shell` is not allow-listed, so the cover-launcher gate does not block it);
    Niagara then renders at stock 340 dpi. **Do not exclude `com.sec.android.app.launcher`**:
    Samsung One UI Launcher/RecentsActivity needs the cover-launcher policy to list cover tasks and
    its Recents panel; it is not the default HOME role, so keeping it allowed does not trigger the
    HOME redirect bug. If you change the default HOME launcher, add the new HOME package to
    `daemon/allow_exclude.txt` too.
    Excluded are ~145 plumbing/factory/telephony/knox/test packages (e.g. `com.android.shell`,
    `android`, qualifiers, setup wizards, test apps) — add any of them back on demand.
  - **On-demand extras:** `.\coverhack.ps1 allow-add <pkg> [pkg ...]` adds installed packages to the
    live allow list (refuses to exceed 280 entries, leaving a safety margin under the 288-icon cap),
    `.\coverhack.ps1 allow-remove <pkg> ...` removes them, `.\coverhack.ps1 allow-list` shows the
    count and the non-launcher extras. Verified: `allow-add com.android.shell` → 180 entries and
    `isPackageEnabledForCoverLauncher("com.android.shell", 0) == true`; `allow-remove` restored the
    previous count and `false`. To add a new default extra permanently, add its package name to
    `daemon/allow_extra.txt` and run `allow-curated`.
  - **Native cover rendering policy (`multistar_cover_widget_policy_list`):** when a package is in
    the allow list, `system_server`'s `CoverLauncherTaskUtils.applyCustomizedDensityScaleIfNeeded()`
    (display 1) looks up the package in `Settings.Secure multistar_cover_widget_policy_list`
    (entries `<AES-CBC base64 package>,-1,1`, key = first 16 bytes of `goodlock_multistar`,
    IV `1..9,16..22`, parsed by `CoverLauncherProperty.updateMultiStarAppList`).
    - entry `-1,1` → `customDensity = 340` (cover native), `sizeScale = 1.0` → normal full-size
      748×720 @340 dpi rendering — this is what MultiStar writes for apps added through its UI.
    - no entry → default “large cover screen” compat sandbox: density = global 480, scale =
      480/280 = 1.714 (`FlipLargeCoverScreenSizeCompatController`), so the task is laid out on a
      1282×1234 @480 dpi canvas and drawn at **0.5833×** (`mCompatSandboxFlags=0x72`,
      `mGlobalScale=0.5833333`) — apps (and even SystemUI) look tiny and touches/pattern drawing
      are mis-scaled.
    `Write-MultiStarPackages` in `coverhack.ps1` therefore writes both the allow list and a
    `-1,1` policy entry for every allowed package (preserving other original policy entries;
    original backed up in `backup/multistar_cover_widget_policy_list_orig.txt`), and the combined
    policy value is stored at `/data/local/tmp/coverhack/multistar_policy.txt`.
    **`com.android.systemui` must be in the allow list and have its `-1,1` policy entry:**
    - The cover screen **Home gesture** launches `com.android.systemui/.subscreen.SubHomeActivity`
      on display 1. If `com.android.systemui` is not in the allow list, `ActivityStarter` logs
      `Launching from CoverLauncher is blocked, ask to open phone. Package=com.android.systemui`
      and the “Open phone to continue.” popup appears, making Home unusable.
    - If it is allow-listed but lacks the `-1,1` policy entry, the cover home / bouncer
      (`SubHomeActivity`, `SubLauncherWindow`, `CoverBouncer`) gets the 0.5833× compat sandbox:
      tiny lock screen and unusable pattern unlock.
    - **MultiStar clobber problem:** MultiStar's plugin runs inside the SystemUI process and its
      `MultiStarImpl.onCreate()` calls `CoverWidgetDBUtil.d()`, which unconditionally overwrites
      `multistar_cover_widget_policy_list` with **8 hardcoded entries** (navercafe, search, dialer,
      music, sbrowser, chrome, firefox, whale — none is systemui). This happens on every SystemUI
      restart and can race with the new SubHomeActivity task creation, leaving it sandboxed.
      `coverhackd` therefore watches the main log for `MultiStar onCreate`
      (`logcat -v brief -T 1 -s MultiStarApp-Impl:D`): after 0.6 s it rewrites the policy list from
      `/data/local/tmp/coverhack/multistar_policy.txt`, and if the cover home/lock screen
      (`SubHomeActivity`/`SubLauncherWindow`/`CoverBouncer`) is focused it runs
      `am start --display 1 -n com.android.systemui/.subscreen.SubHomeActivity` to re-deliver the
      home intent, which re-runs `applyCustomizedDensityScaleIfNeeded()` on the existing task and
      removes the sandbox without killing SystemUI. Verified over repeated
      `am crash --user 0 com.android.systemui` cycles: cover home/lock screen stays
      `sw308dp w352dp h308dp 340dpi` with no `mGlobalScale=0.5833333`, and pattern unlock works.
    **Sharp smaller UI instead of blurry downscaling:** the 0.5833× sandbox above is blurry
    because a 1282×1234 buffer is resampled down to 748×720. To fit more content without blur,
    change the policy entry's `customDensity` (second field) while keeping `sizeScale = 1`:
    `system_server` then sets `task.mCustomizedCoverDensity = <dpi>` and creates no SizeCompatPolicy,
    so the app lays out directly at 748×720 physical pixels. Remember Android density semantics:
    px = dp × dpi/160, so **lower than 340 dpi = smaller UI / more content** and **higher than
    340 dpi = bigger UI / less content** (e.g. 420 dpi made everything huge — that was the wrong
    direction). 280 dpi is the same effective density the old blurry 0.5833× sandbox emulated
    (480 × 0.5833 = 280 dpi) but rendered natively 1:1, so it is sharp.
    `.\coverhack.ps1 app-density <dpi>` sets this for every allowed package (stored in
    `daemon/app_density.txt`, preserved by `allow-curated` / `allow-add` / `allow-remove`), always
    excluding `com.android.systemui*` (kept at `-1,1` = 340 dpi so the cover home/lock screen stays
    stock-size). `.\coverhack.ps1 app-density default` resets to 340 dpi; range 200–560.
    Verified: Settings at 280 dpi has density 280 with bounds 748×720 and no `mGlobalScale`;
    “Settings” title is ~129×47 px (vs ~155×56 at 340) and the “Connections / Connected devices”
    rows move up ~100 px so more items fit. Apps that were already open keep their old density
    until reopened/force-stopped.
    Apps that were opened before the policy list was written may keep their old scaled task until
    they are reopened/force-stopped.
  - **Full mode (optional fallback):** `.\coverhack.ps1 allow-all-apps` puts all installed
    packages except the excluded launchers into the list, which exceeds MultiStar's icon cap. It
    therefore disables MultiStar (`pm disable-user --user 0 com.samsung.android.multistar`) and
    touches `/data/local/tmp/coverhack/full_allow_list`; `coverhackd`'s event watcher re-disables
    MultiStar whenever it sees `am_proc_start ... com.samsung.android.multistar` while that marker
    exists (needed because opening Good Lock / Galaxy Store can silently re-enable MultiStar). Run
    `allow-curated` to go back to the 180-entry list and re-enable MultiStar. Full mode also writes
    policy entries for every included package (including `com.android.systemui`).
- **Live verification of the bypass:** on display 1, `am start --display 1 -a com.samsung.intent.action.COLOR_THEME_SETTINGS`
  now opens `ColorThemeSettingActivity` and its real UI is usable on the cover screen (UI dump:
  “Wallpaper colors”, “Basic colors”, palette swatches, “Apply palette to app icons”, “Apply”);
  no `Launching from CoverLauncher is blocked` log line and no “Open phone to continue.” popup.
  Before the change the same action produced that exact blocked log and the AODService popup.
- `allow-curated` rebuilds the list from the currently installed packages (all launcher activities
  + `daemon/allow_extra.txt`), so re-run it after installing new apps. `allow-add` / `allow-remove`
  edit the live list on demand. The values are pushed to `/data/local/tmp/coverhack/multistar_list.txt`
  and applied on-device with `$(cat ...)` (too long for one Windows command line). The original
  15-app value is backed up in `backup/multistar_setting_repository_orig.txt`.
- Verified with binder helpers run as shell via `app_process` (`tools/ClCheck.java` compiled to
  `/data/local/tmp/coverhack/clcheck.dex`, and `tools/PkgScan.java` → `/data/local/tmp/coverhack/pkgscan.dex`
  which counted 317 of 538 packages having activities): `isPackageEnabledForCoverLauncher(...)` →
  `true` for `dressroom`, `themestore`, `aodservice`, `whatsapp`, … (180 entries in curated mode;
  `getCoverLauncherEnabledAppListByType(0,1)` returns the same count). The native
  type-0 list remains 0, so SystemUI's built-in “Apps” widget still has nothing; the allow check
  itself passes for every listed package, and any launcher on display 1 can open them.
- During testing, display `screen_off_timeout` and the ADB install verifier settings were
  temporarily changed; they were restored afterwards (`screen_off_timeout=30000`, verifier
  settings deleted).

---

## Physical keyboards & Samsung Keyboard

When using a physical keyboard (Bluetooth or USB-OTG) with the phone, Samsung Keyboard
(`com.samsung.android.honeyboard`) can still pop up and compete with it. Disable it for user 0:

```sh
adb shell pm disable-user --user 0 com.samsung.android.honeyboard
```

Convenience wrappers:

```powershell
.\coverhack.ps1 keyboard-off      # same command via coverhack.ps1
.\coverhack.ps1 keyboard-on       # re-enable Samsung Keyboard
```

On-device (no PC needed, e.g. from a terminal app):

```sh
sh /data/local/tmp/coverhack/coverhack.sh keyboard off
sh /data/local/tmp/coverhack/coverhack.sh keyboard on
```

Notes:

- `disable-user` disables the package for user 0 without uninstalling it or deleting its data;
  `pm enable --user 0 com.samsung.android.honeyboard` reverses it.
- Safe here because **Gboard** (`com.google.android.inputmethod.latin`) is already installed and
  set as the default IME on this phone (`settings get secure default_input_method` →
  `com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME`), so you keep an
  on-screen keyboard when no physical keyboard is connected.
- If your default IME is still Samsung Keyboard before disabling it, enable/select another IME
  first (`ime enable` / `ime set`, or Settings → General management → Keyboard list and default),
  otherwise you could be left without an on-screen keyboard.
- Check current state:

  ```sh
  adb shell pm list packages -d | grep honeyboard   # listed here = disabled
  adb shell settings get secure default_input_method
  ```

- Disabling Samsung Keyboard does not configure the physical keyboard itself; it just removes
  Samsung Keyboard from the input-method competition.

### Keyboard Guard companion app

> The Keyboard Guard feature is now integrated into the **CoverHack companion app** below
> (repository root, `com.ferreirapablo.coverhack`), which also bundles the daemon and all tweaks and
> removes the PC dependency via Shizuku. The standalone `keyboardguard/` source is kept for existing
> installs.

`keyboardguard/` contains **Keyboard Guard** (`com.opencode.imeguard`), a small foreground-service
app that toggles the remaining soft keyboards automatically: while a physical keyboard is connected
it clears `enabled_input_methods` / `default_input_method` (saving the previous values), and when
the physical keyboard disconnects it restores Gboard + Google voice typing with Gboard as default.

```sh
cd keyboardguard
bash build.sh                                        # builds KeyboardGuard.apk (needs Android SDK)
adb install -r KeyboardGuard.apk
adb shell pm grant com.opencode.imeguard android.permission.WRITE_SECURE_SETTINGS
adb shell pm grant com.opencode.imeguard android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +com.opencode.imeguard
adb shell am start -n com.opencode.imeguard/.MainActivity
```

`com.opencode.imeguard` is listed in `daemon/allow_extra.txt` so it is included by
`allow-curated`; on an already configured phone add it on demand with
`.\coverhack.ps1 allow-add com.opencode.imeguard`. It has a launcher UI with status and
Start/Stop/Sync Now buttons, and can be opened on the cover screen with
`adb shell am start --display 1 -n com.opencode.imeguard/.MainActivity`.

### CoverHack companion app (integrated, Shizuku)

The repository root contains **CoverHack** (`com.ferreirapablo.coverhack`): a modern, cover-screen-friendly
Android app that bundles `coverhackd` + helper scripts and drives them through
[Shizuku](https://shizuku.rikka.app/) (no root). After the one-time Shizuku setup, no PC is needed —
not even after a reboot, when Shizuku can be restarted on-device with Wireless debugging.

- **Home**: daemon status/lid/rotation/keyboards, Start/Restart/Stop, Recents, Launcher,
  rotation 0°/90°/180°/270°, and automation toggles (auto-start daemon, auto-launcher, swipe-up-hold
  Recents).
- **Cover**: selectable cover launcher (Choose launcher / Open now), curated allow list,
  add/remove package, full mode, app-density chips (Default/280/300/320/360), gesture/button
  navigation, taskbar off/on.
- **Keys**: integrated Keyboard Guard (permission status, Start/Stop/Sync Now, grant permissions via
  Shizuku), rotation mode selector (Keyboard Cmd+1-4, long-press Volume Up/Down, or Auto-rotate by device orientation), plus Samsung Keyboard
  disable/enable.
- **Log**: daemon log tail.

Build and install (see `../README.md` for full details):

```powershell
cd ..
.\build.ps1                       # builds CoverHack.apk (debug-signed)
adb install -r CoverHack.apk
```

Then install/start Shizuku on the phone, open CoverHack, grant Shizuku permission, and tap
**Curated** on the Cover tab. `com.ferreirapablo.coverhack` is listed in `daemon/allow_extra.txt` and
is also a launchable app, so `allow-curated` includes it automatically.

---

## On-device layout (`/data/local/tmp/coverhack/`)

| File | Purpose |
|---|---|
| `coverhackd` | static ARM64 daemon (source: `daemon/coverhackd.c`) |
| `start.sh` / `stop.sh` | restart / stop daemon |
| `ctl.sh` | send a command to the daemon's control socket (`127.0.0.1:47111`) |
| `coverhack.sh` | direct ADB-shell commands that work even without the daemon |
| `launcher.conf` | selected cover launcher component (`pkg/activity`); default Niagara |
| `rotation_hotkeys.conf` | rotation mode: `keyboard` (Cmd+1..4, default), `volume`, or `auto` |
| `daemon.log`, `daemon.pid`, `daemon.lock` | runtime files |

### Direct commands (adb shell, no daemon needed)

```sh
sh /data/local/tmp/coverhack/coverhack.sh recents        # open Recents on display 1
sh /data/local/tmp/coverhack/coverhack.sh launcher       # open the selected cover launcher on display 1
sh /data/local/tmp/coverhack/coverhack.sh nav gesture    # enable native gesture navigation (global)
sh /data/local/tmp/coverhack/coverhack.sh nav buttons    # back to stock buttons (global)
sh /data/local/tmp/coverhack/coverhack.sh taskbar off    # remove One UI Taskbar dock (gesture mode)
sh /data/local/tmp/coverhack/coverhack.sh taskbar on     # restore the Taskbar dock
sh /data/local/tmp/coverhack/coverhack.sh keyboard off   # disable Samsung Keyboard (for physical keyboards)
sh /data/local/tmp/coverhack/coverhack.sh keyboard on    # re-enable Samsung Keyboard
sh /data/local/tmp/coverhack/coverhack.sh rotate 1       # lock rotation 0..3
sh /data/local/tmp/coverhack/coverhack.sh rotate+        # step +90
sh /data/local/tmp/coverhack/coverhack.sh rotate-        # step -90
sh /data/local/tmp/coverhack/coverhack.sh reset          # rotation 0
sh /data/local/tmp/coverhack/coverhack.sh launch pkg/act # start activity on display 1
sh /data/local/tmp/coverhack/coverhack.sh status
```

Raw commands underneath:

```sh
wm fixed-to-user-rotation -d 1 enabled
wm user-rotation -d 1 lock <0|1|2|3>
am start -n com.sec.android.app.launcher/com.android.quickstep.RecentsActivity --display 1
```

Optional UI sizing on the cover display (not enabled by default; reset with `wm ... reset -d 1`):

```sh
wm size 700x674 -d 1      # or any WxH;  wm size reset -d 1
wm density 300 -d 1       # denser UI;     wm density reset -d 1
```

### Daemon control socket (127.0.0.1:47111)

Line commands: `ping`, `status`, `recents`, `launcher`, `niagara on|off`, `nav gesture`,
`nav buttons`, `recents` (open now), `recents on|off` (toggle the swipe-up-hold trigger), `rotate` / `rotate_cw`, `rotate_ccw`, `rotate <0..3>`, `reset`, `stop`. Example:

```sh
printf 'recents\n' | nc 127.0.0.1 47111
```

---

## How it works

1. **Rotation** — Samsung never enables `fixed-to-user-rotation` for display 1, so
   `wm user-rotation -d 1 lock N` alone is ignored. Running
   `wm fixed-to-user-rotation -d 1 enabled` first makes WindowManager honour
   `wm user-rotation -d 1 lock N`. Rotation 0 = 748×720 (default), 1/3 = 720×748 (portrait-ish),
   2 = 748×720 upside down. The state lives in memory and resets on reboot.
2. **Recents** - the cover display's 3-button nav bar only has Home and Back
   (`config_navBarB5CoverLayout = "space,home,gap,back,space;;"` in SystemUI), and
   `KEYCODE_APP_SWITCH` does nothing on display 1. Starting Samsung Launcher's
   `RecentsActivity` explicitly on `--display 1` renders the full Task Manager there
   (task cards, Close all, suggested app icons, search, more options).
   Two cover-specific fixes in `coverhackd`:
   - **Opening apps from Recents:** Samsung Launcher's `ShellTransitionManager`
     (`getActivityLaunchOptions`) hardcodes `ActivityOptions.setLaunchDisplayId(0)` for a tapped
     Recents card. On the cover screen the chosen task is therefore brought to the front on
     display 0 (the off inner screen) while Recents stays visible on display 1, so tapping a card
     looks like it does nothing. `coverhackd` watches `logcat -b events` for
     `wm_task_to_front ... [0,<taskId>,0]`; when RecentsActivity is focused on display 1 it runs
     `am display move-stack <taskId> 1`, moving the same task/state to the cover display. Verified
     with `am display move-stack` (root task moved from display 0 to display 1, bounds 748×720).
   - **Recents not opening / closing itself:** while opening Recents, transient
     `input_focus` events for `SubLauncherWindow`/`SubHomeActivity` could make the Niagara
     auto-home watcher launch Niagara over Recents. `do_recents()` now sets an 1.8 s guard that
     suppresses the Niagara trigger, and `trigger_niagara_home` waits 0.25 s and re-checks that the
     cover home is still focused before launching Niagara (so it backs off if RecentsActivity won).
3. **On-device triggers** — `coverhackd` (uid 2000) reads raw input devices passively:
   - `flip` (`SW_LID` hinge switch: 1 closed / 0 open)
   - `sec_touchscreen2` (cover touchscreen, multi-touch protocol B, event number varies by boot)
   - every input device whose key capabilities include `KEY_LEFTMETA`/`KEY_RIGHTMETA`, `KEY_1..4`
     and `KEY_A` (e.g. the Bluetooth `M4 Keyboard` on `/dev/input/event11`). No `EVIOCGRAB` is
     used, so typing goes to Android normally; the device list is rescanned every 1.5 s so
     keyboards can connect/disconnect after the daemon starts. If a keyboard read fails with
     `ENODEV` it is closed and picked up again when it reconnects. Note: event numbers can
     change across reboots/hotplug, which is why the daemon probes capabilities instead of
     hardcoding `/dev/input/eventN`.

   Gestures/shortcuts implemented in `daemon/coverhackd.c`:
   - physical keyboard `Cmd/Meta + 1|2|3|4` (left or right Meta) → `set_rotation(0|1|2|3)` =
     `wm fixed-to-user-rotation -d 1 enabled; wm user-rotation -d 1 lock <0|1|2|3>` (0/90/180/270°)
   - touch single-finger swipe up ≥ 110 px from the bottom 52 px zone, held ≥ 330 ms →
     open Recents on display 1 (raw touch mapped per display rotation); after release a
     conditional re-fire brings Recents back only if the cover home screen won the race
   - control-socket commands `launcher` (open Niagara), `niagara on|off` (auto-show Niagara
     whenever the unlocked cover home gains focus), `nav gesture` / `nav buttons` (toggle the
     native gesture-navigation overlay), `rotate`/`rotate <N>`/`reset`
   - child `logcat -b events` watcher for `Focus entering ... SubLauncherWindow` events (see
     the Niagara section above) — gated by lid state, a 600 ms debounce and a live
     `mCurrentFocus` check before running `am start --display 1 -n bitpit.launcher/.ui.HomeActivity`
   - child main-log watcher for `MultiStar onCreate` → restores the native-rendering policy list
     and re-applies it to the cover home task (see the allow-list section)

   Volume keys are not opened or grabbed at all, so they behave as normal system volume keys.
   The daemon detaches (`--daemon`, double-fork + `setsid`) so it survives adb disconnect; it
   also rotates its log at 256 KB and enforces a single instance with `flock`.

### Reverting everything

```powershell
.\coverhack.ps1 nav-buttons     # restore stock button navigation (both screens)
.\coverhack.ps1 taskbar-on      # optional: restore One UI taskbar dock
.\coverhack.ps1 niagara off     # optional: stop auto-showing Niagara on the cover home
.\coverhack.ps1 stop
adb shell "wm user-rotation -d 1 lock 0; wm fixed-to-user-rotation -d 1 disabled; wm size reset -d 1; wm density reset -d 1; rm -rf /data/local/tmp/coverhack"
adb uninstall ch.deletescape.lawnchair
```

Restore the original MultiStar cover app list and re-enable MultiStar (undo allow-all-apps):

```powershell
$orig = Get-Content backup\multistar_setting_repository_orig.txt -Raw
$origPolicy = Get-Content backup\multistar_cover_widget_policy_list_orig.txt -Raw
adb shell "settings put secure multistar_setting_repository '$($orig.Trim())'; settings put secure multistar_cover_widget_policy_list '$($origPolicy.Trim())'; rm -f /data/local/tmp/coverhack/full_allow_list; pm enable --user 0 com.samsung.android.multistar"
```

A simple reboot also clears the rotation override and stops the daemon. The gesture-mode overlay
persists across reboot, so use `nav-buttons` (or the Settings > Display > Navigation bar UI) to go
back to buttons.

---

## Repo contents

```
coverhack.ps1          PC helper (install/start/stop/restart/status/log/recents/launcher/niagara/
                       allow-all-apps/nav-*/taskbar-*/keyboard-*/rotate*/reset/launch)
../                    CoverHack companion APK root (daemon + tweaks + Keyboard Guard via Shizuku)
keyboardguard/         standalone Keyboard Guard app source (superseded by CoverHack app)
.gitignore             keeps device-specific / local files out of git
tools/ClCheck.java     binder helper run as shell via app_process (checks cover-launcher allow list)
tools/PkgScan.java     binder helper (lists installed packages that declare activities)
daemon/allow_extra.txt curated non-launcher packages added on top of all launchable apps (109 entries)
daemon/allow_exclude.txt packages that must never be in the cover allow list (default HOME launcher)
daemon/app_density.txt chosen cover app density in dpi (currently 280 = smaller UI; `app-density default` = 340)
daemon/coverhackd.c    daemon source (C, NDK)
daemon/coverhackd      compiled static ARM64 binary
daemon/start.sh        start/restart script (on device)
daemon/stop.sh         stop script (on device)
daemon/ctl.sh          control-socket client (on device)
daemon/coverhack.sh    direct adb shell command helper (on device)
```

Not in the repo (device-specific, listed in `.gitignore`):

```
backup/                settings dumps + original MultiStar values captured from YOUR phone before changes
coverhack.local.ps1    optional local defaults for your device serial / wireless debugging address
```

The revert section below uses `backup/multistar_setting_repository_orig.txt` and
`backup/multistar_cover_widget_policy_list_orig.txt`; they are created on your PC the first time
you run `allow-curated` or `allow-all-apps`, so keep your local `backup/` folder.

Rebuild the daemon (optional, see [Full setup from scratch](#full-setup-from-scratch) step 7):

```powershell
cd daemon
& "<ANDROID_SDK>\ndk\<version>\toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android21-clang.cmd" -O2 -static -Wall -Wextra -o coverhackd coverhackd.c
```
