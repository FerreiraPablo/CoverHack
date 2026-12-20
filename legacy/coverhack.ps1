#requires -Version 5.1
<#
  coverhack.ps1 - manage the cover-screen hack daemon on the Galaxy Z Flip 6 (SM-F741U)

  Quick start:
    .\coverhack.ps1 start          push daemon + scripts and start it (survives unplugging / adb disconnect)
    .\coverhack.ps1 status         daemon status, cover rotation, focused window on the cover screen
    .\coverhack.ps1 log            show the last lines of the daemon log

  Cover-screen controls while folded (handled by the daemon):
    Cmd/Meta + 1 (physical kbd)    cover rotation 0 deg (normal)
    Cmd/Meta + 2                   cover rotation 90 deg
    Cmd/Meta + 3                   cover rotation 180 deg
    Cmd/Meta + 4                   cover rotation 270 deg
    swipe up & hold on cover       open Recents / Task Manager on the cover screen
                                   (disable/enable the gesture: .\coverhack.ps1 recents-trigger off|on,
                                    aliases: .\coverhack.ps1 recents off|on; plain `recents` opens it manually)
    volume keys                    stock system behavior (not grabbed / not intercepted)

  Cover-screen gesture navigation (native Home / Back, swipe-up-hold Recents):
    .\coverhack.ps1 nav-gesture         enable native gesture navigation (global; both screens)
                                        Cover: swipe up = Home, edge swipe = Back, swipe up & hold = Recents
    .\coverhack.ps1 nav-buttons         back to stock button navigation (cover has Home + Back buttons)

  Cover taskbar dock (appears when gesture navigation is enabled):
    .\coverhack.ps1 taskbar-off         disable the big bottom dock + restart launcher
    .\coverhack.ps1 taskbar-on          bring the One UI taskbar dock back

  Physical keyboards:
    .\coverhack.ps1 keyboard-off        disable Samsung Keyboard (pm disable-user --user 0 com.samsung.android.honeyboard)
    .\coverhack.ps1 keyboard-on         re-enable Samsung Keyboard

  Normal launcher on the cover screen:
    .\coverhack.ps1 launcher            open the selected cover launcher on display 1
    .\coverhack.ps1 launcher-set pkg/act  select the cover launcher (persisted in launcher.conf)
    .\coverhack.ps1 auto-launcher on|off  auto-open the selected launcher on the unlocked cover home
    .\coverhack.ps1 rotation-hotkeys keyboard|volume|auto  rotation mode (hotkeys or app-driven auto-rotate)
    .\coverhack.ps1 launch pkg/act      launch any activity on the cover display
    .\coverhack.ps1 niagara on|off      auto-show Niagara whenever the unlocked cover home gets focus
                                        (default on: on unlock and after Home gestures); off = Samsung cover home
    .\coverhack.ps1 allow-curated       curated allow list (all launchable apps + important extras from daemon/allow_extra.txt,
                                        ~179 packages) so MultiStar stays enabled and its cover widget stays under the
                                        288-icon RemoteViews bitmap limit; bypasses "Open phone to continue" prompts
    .\coverhack.ps1 app-density 280      render cover apps at 280 dpi: LOWER than 340 = smaller UI / more content
                                        (higher than 340 would make UI bigger). Native 748x720 pixels, so text/icons
                                        stay sharp; SystemUI lock screen/home stays 340 dpi. Range 200-560.
    .\coverhack.ps1 app-density default  back to native 340 dpi for all cover apps
    .\coverhack.ps1 allow-add pkg...    add package(s) to the allow list on demand (limit 280 entries)
    .\coverhack.ps1 allow-remove pkg... remove package(s) from the allow list
    .\coverhack.ps1 allow-list          show allowed count and non-launcher extras
    .\coverhack.ps1 allow-all-apps      full bypass: ALL installed packages (538) + MultiStar disabled/guarded
                                        (its widget crashes above 288 icons; use allow-curated to get MultiStar back)

  Manual commands (work with or without the daemon running):
    .\coverhack.ps1 recents             open Recents on the cover screen (manual, even if trigger disabled)
    .\coverhack.ps1 recents-trigger off disable the swipe-up-hold daemon trigger (alias: recents off)
    .\coverhack.ps1 recents-trigger on  re-enable the swipe-up-hold daemon trigger (alias: recents on)
    .\coverhack.ps1 rotate [0..3]       lock cover rotation (0=normal, 1/3=sideways, 2=upside down)
    .\coverhack.ps1 rotate+             rotate cover +90 deg
    .\coverhack.ps1 rotate-             rotate cover -90 deg
    .\coverhack.ps1 reset               cover rotation back to 0
    .\coverhack.ps1 stop                stop the daemon (keyboard/touch triggers disabled; volume keys are stock anyway)
    .\coverhack.ps1 install             only push daemon + helper scripts to /data/local/tmp/coverhack

  If the phone is not listed by `adb devices`, plug it in via USB or run:
    adb connect <phone-ip>:<wireless-debugging-port>
  and optionally pass -Serial <id> or -Wireless <ip:port>.
  You can also save defaults in an optional, gitignored coverhack.local.ps1 next to this script:
    $Serial = "<adb serial>"
    $Wireless = "<phone-ip>:<wireless-debugging-port>"
#>
param(
  [Parameter(Position = 0)][string]$Command = "status",
  [Parameter(Position = 1, ValueFromRemainingArguments = $true)][string[]]$Rest,
  [string]$Serial,
  [string]$Wireless
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$devDir = Join-Path $root "daemon"
$remoteDir = "/data/local/tmp/coverhack"

# Optional local config (gitignored) with your device serial / wireless debugging address.
$localConfig = Join-Path $root "coverhack.local.ps1"
if (Test-Path $localConfig) { . $localConfig }
if (-not $Serial -and $env:COVERHACK_SERIAL) { $Serial = $env:COVERHACK_SERIAL }
if (-not $Wireless -and $env:COVERHACK_WIRELESS) { $Wireless = $env:COVERHACK_WIRELESS }

function Get-AdbDevices {
  $lines = & adb devices 2>$null | Select-Object -Skip 1
  $devs = @()
  foreach ($l in $lines) {
    if ($l -match '^(\S+)\s+device') { $devs += $Matches[1] }
  }
  return $devs
}

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
  throw "adb was not found on PATH."
}

$script:Target = $null
function Resolve-Target {
  if ($script:Target) { return $script:Target }
  if ($Serial) { $script:Target = $Serial; return $script:Target }
  $devs = Get-AdbDevices
  # When several devices are attached, prefer a Galaxy Z Flip 6 (SM-F741U / b6qsqw).
  $lines = & adb devices -l 2>$null | Select-Object -Skip 1
  foreach ($l in $lines) {
    if ($l -match '^(\S+)\s+device') {
      $ser = $Matches[1]
      if ($l -match 'model:SM_F741U' -or $l -match 'product:b6qsqw') {
        $script:Target = $ser; return $script:Target
      }
    }
  }
  if ($Wireless) {
    if ($devs -contains $Wireless) { $script:Target = $Wireless; return $script:Target }
    Write-Host "No adb device listed; trying: adb connect $Wireless"
    & adb connect $Wireless | Out-Host
    Start-Sleep -Milliseconds 900
    $devs = Get-AdbDevices
    if ($devs -contains $Wireless) { $script:Target = $Wireless; return $script:Target }
    throw "No adb device reachable at $Wireless. Enable Wireless debugging and check the current port, then run: adb connect <phone-ip>:<port>"
  }
  if ($devs.Count -eq 1) { $script:Target = $devs[0]; return $script:Target }
  if ($devs.Count -eq 0) {
    throw "No adb device connected. Plug in USB with USB debugging enabled, or run: adb connect <phone-ip>:<port> and pass -Wireless <ip:port> (or save it in coverhack.local.ps1)."
  }
  throw "Multiple adb devices connected ($($devs -join ', ')). Pick one with -Serial <id> (or save it in coverhack.local.ps1)."
}

function Invoke-Adb {
  $t = Resolve-Target
  & adb -s $t @args
}

function Push-Files {
    Invoke-Adb shell "mkdir -p $remoteDir" | Out-Null
  $files = @("coverhackd", "start.sh", "stop.sh", "ctl.sh", "coverhack.sh") | ForEach-Object { Join-Path $devDir $_ }
    Invoke-Adb push @files "$remoteDir/" | Out-Null
    Invoke-Adb shell "chmod 755 $remoteDir/*" | Out-Null
}

function Get-InstalledPackages {
  $raw = Invoke-Adb shell 'pm list packages --user 0'
  $pkgs = @()
  foreach ($line in @($raw)) {
    if ("$line" -match '^package:([A-Za-z0-9_.]+)\s*$') { $pkgs += $Matches[1] }
  }
  return @($pkgs | Sort-Object -Unique)
}

function Get-LaunchablePackages {
  $raw = Invoke-Adb shell 'cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER'
  $pkgs = @()
  foreach ($line in @($raw)) {
    if ("$line" -match '^\s+([A-Za-z0-9_.]+)/[A-Za-z0-9_.$]+$') { $pkgs += $Matches[1] }
  }
  return @($pkgs | Sort-Object -Unique)
}

function Read-MultiStarParts {
  $raw = Invoke-Adb shell 'settings get secure multistar_setting_repository'
  $repo = (@($raw) -join "`n").Trim()
  if (-not $repo -or $repo -eq "null") { throw "multistar_setting_repository is empty/unset." }
  $parts = $repo.Split('/')
  if ($parts.Count -lt 26) { throw "Unexpected multistar_setting_repository format (parts=$($parts.Count))." }
  return ,$parts
}

function Get-CurrentAllowList {
  $parts = Read-MultiStarParts
  return @($parts[20].Split(';') | Where-Object { $_ -ne '' } | Sort-Object -Unique)
}

function Get-DefaultHomePackage {
  $out = Invoke-Adb shell "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr -d '\r'"
  $comp = @($out | ForEach-Object { "$_".Trim() } | Where-Object { $_ -match '^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$' -and $_ -notmatch 'FallbackHome|ResolverActivity' -and -not $_.StartsWith('android/') } | Select-Object -Last 1)
  if ($comp.Count -gt 0) { return ($comp[0] -split '/')[0] }
  return $null
}

function Get-ExcludedPackages {
  $list = @()
  $f = Join-Path $devDir "allow_exclude.txt"
  if (Test-Path $f) {
    $list = @(Get-Content $f | ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') })
  }
  $homePkg = Get-DefaultHomePackage
  if ($homePkg -and $homePkg -ne 'com.sec.android.app.launcher' -and $list -notcontains $homePkg) {
    $list += $homePkg
  }
  return $list
}

# MultiStar's multistar_cover_widget_policy_list holds AES-CBC encrypted package names with the
# cover rendering policy "<customDensity>,<sizeScale>". system_server (CoverLauncherTaskUtils) uses:
#   -1,1  -> native cover rendering (340 dpi, full 748x720, scale 1.0)
#   (no entry) -> default "large cover screen" compat sandbox: 480 dpi canvas scaled by 480/280 =
#                 1.714 down to 0.5833x, which makes the app look tiny on the cover screen.
# MultiStar writes -1,1 entries for apps added through its UI; we add the same for every package
# we put into the allow list so hand-added apps also render full-size on the cover screen.
# Key is first 16 bytes of "goodlock_multistar"; IV = 1..9,16..22 (Samsung CoverLauncherConstants).
function Protect-MultiStarPackageName([string]$pkg) {
  $aes = [System.Security.Cryptography.Aes]::Create()
  $aes.Mode = [System.Security.Cryptography.CipherMode]::CBC
  $aes.Padding = [System.Security.Cryptography.PaddingMode]::PKCS7
  $aes.Key = [Text.Encoding]::ASCII.GetBytes('goodlock_multist')
  $aes.IV = [byte[]](1,2,3,4,5,6,7,8,9,16,17,18,19,20,21,22)
  $enc = $aes.CreateEncryptor()
  $plain = [Text.Encoding]::UTF8.GetBytes($pkg)
  $cipher = $enc.TransformFinalBlock($plain, 0, $plain.Length)
  return [Convert]::ToBase64String($cipher)
}

function Unprotect-MultiStarPackageName([string]$b64) {
  $aes = [System.Security.Cryptography.Aes]::Create()
  $aes.Mode = [System.Security.Cryptography.CipherMode]::CBC
  $aes.Padding = [System.Security.Cryptography.PaddingMode]::PKCS7
  $aes.Key = [Text.Encoding]::ASCII.GetBytes('goodlock_multist')
  $aes.IV = [byte[]](1,2,3,4,5,6,7,8,9,16,17,18,19,20,21,22)
  $dec = $aes.CreateDecryptor()
  $cipher = [Convert]::FromBase64String($b64)
  $plain = $dec.TransformFinalBlock($cipher, 0, $cipher.Length)
  return [Text.Encoding]::UTF8.GetString($plain)
}

function Get-CoverAppDensity {
  $f = Join-Path $devDir "app_density.txt"
  if (Test-Path $f) {
    foreach ($line in Get-Content $f) {
      $t = "$line".Trim()
      if (-not $t -or $t.StartsWith('#')) { continue }
      $n = 0
      if ([int]::TryParse($t, [ref]$n) -and $n -ge 200 -and $n -le 560) { return $n }
    }
  }
  return -1
}

function Write-CoverPolicyList([string[]]$allowed) {
  $raw = ((Invoke-Adb shell 'settings get secure multistar_cover_widget_policy_list') -join "`n").Trim()
  $backupDir = Join-Path (Split-Path -Parent $root) "backup"
  $backupPolicy = Join-Path $backupDir "multistar_cover_widget_policy_list_orig.txt"
  if (-not (Test-Path $backupPolicy) -and $raw -and $raw -ne "null") {
    New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
    Set-Content -Path $backupPolicy -Value $raw -Encoding ascii -NoNewline
  }
  $entries = @{}
  if ($raw -and $raw -ne "null") {
    foreach ($e in $raw.Split(';')) {
      if (-not $e) { continue }
      $p = $e.Split(',')
      if ($p.Count -lt 3) { continue }
      try { $pkg = Unprotect-MultiStarPackageName $p[0] } catch { continue }
      $entries[$pkg] = $e
    }
  }
  $appDensity = Get-CoverAppDensity
  foreach ($pkg in $allowed) {
    if ($pkg -eq 'com.android.systemui' -or $pkg -like 'com.android.systemui.*') {
      # SystemUI's cover home / lock screen must stay at native 340 dpi
      $entries[$pkg] = "$(Protect-MultiStarPackageName $pkg),-1,1"
    } elseif ($appDensity -gt 0) {
      # customDensity + sizeScale 1.0: render at native 748x720 pixels with layout density <dpi>.
      # Remember Android density: px = dp * dpi/160, so LOWER dpi = smaller elements (more content
      # fits), HIGHER dpi = bigger elements. No bitmap downscaling, so text/icons stay sharp.
      $entries[$pkg] = "$(Protect-MultiStarPackageName $pkg),$appDensity,1"
    } else {
      $entries[$pkg] = "$(Protect-MultiStarPackageName $pkg),-1,1"
    }
  }
  $policy = (@($entries.Values | Sort-Object) -join ';')
  $tmp = Join-Path ([IO.Path]::GetTempPath()) "coverhack_multistar_policy.txt"
  [IO.File]::WriteAllText($tmp, $policy, [Text.Encoding]::ASCII)
  Invoke-Adb push $tmp "$remoteDir/multistar_policy.txt" | Out-Null
  Remove-Item -Force $tmp -ErrorAction SilentlyContinue
  Invoke-Adb shell 'settings put secure multistar_cover_widget_policy_list "$(cat /data/local/tmp/coverhack/multistar_policy.txt)"' | Out-Null
}

function Write-MultiStarPackages([string[]]$pkgs) {
  $all = @($pkgs | Where-Object { $_ } | Sort-Object -Unique)
  $parts = Read-MultiStarParts
  $backupDir = Join-Path (Split-Path -Parent $root) "backup"
  $backup = Join-Path $backupDir "multistar_setting_repository_orig.txt"
  if (-not (Test-Path $backup)) {
    New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
    Set-Content -Path $backup -Value ($parts -join '/') -Encoding ascii -NoNewline
  }
  $parts[20] = ($all -join ';')
  $parts[25] = (($all | ForEach-Object { "$_,0" }) -join ';')
  $new = $parts -join '/'
  # value can be tens of KB (too long for one Windows command line): push and cat on-device
  $tmp = Join-Path ([IO.Path]::GetTempPath()) "coverhack_multistar_repo.txt"
  [IO.File]::WriteAllText($tmp, $new, [Text.Encoding]::ASCII)
  Invoke-Adb push $tmp "$remoteDir/multistar_list.txt" | Out-Null
  Remove-Item -Force $tmp -ErrorAction SilentlyContinue
  Invoke-Adb shell 'settings put secure multistar_setting_repository "$(cat /data/local/tmp/coverhack/multistar_list.txt)"'
  Write-CoverPolicyList $all
  return $all.Count
}

$cmd = $Command.ToLower()
$argLine = ($Rest -join " ").Trim()

switch ($cmd) {
  "install" {
    Push-Files
    Write-Host "Pushed coverhackd + scripts to $remoteDir on $(Resolve-Target)"
  }
  "start" {
    Push-Files
    Invoke-Adb shell "sh $remoteDir/start.sh"
  }
  "restart" {
    Push-Files
    Invoke-Adb shell "sh $remoteDir/start.sh"
  }
  "stop" {
    Invoke-Adb shell "sh $remoteDir/stop.sh"
  }
  "status" {
    Write-Host "device: $(Resolve-Target)"
    Invoke-Adb shell "sh $remoteDir/ctl.sh status 2>/dev/null || echo 'daemon: not running'"
    Invoke-Adb shell 'echo "rotation: $(wm user-rotation -d 1 2>/dev/null)  fixed-to-user: $(wm fixed-to-user-rotation -d 1 2>/dev/null)"; dumpsys window | grep mCurrentFocus | tail -1'
  }
  "log" {
    Invoke-Adb shell "tail -n 40 $remoteDir/daemon.log"
  }
  "recents" {
    if ($argLine -in @("on", "off")) {
      Invoke-Adb shell "sh $remoteDir/ctl.sh recents $argLine"
    } else {
      Invoke-Adb shell "sh $remoteDir/ctl.sh recents"
    }
  }
  "recents-trigger" {
    if ($argLine -notin @("on", "off")) { throw "Usage: .\coverhack.ps1 recents-trigger on|off" }
    Invoke-Adb shell "sh $remoteDir/ctl.sh recents $argLine"
  }
  "launcher" {
    Invoke-Adb shell "sh $remoteDir/ctl.sh launcher"
  }
  "launcher-set" {
    if (-not $argLine) { throw "Usage: .\coverhack.ps1 launcher-set <pkg/activity>" }
    Invoke-Adb shell "sh $remoteDir/ctl.sh launcher set $argLine"
  }
  "launcher-get" {
    Invoke-Adb shell "sh $remoteDir/ctl.sh launcher get"
  }
  "auto-launcher" {
    if ($argLine -notin @("on", "off")) { throw "Usage: .\coverhack.ps1 auto-launcher on|off" }
    Invoke-Adb shell "sh $remoteDir/ctl.sh auto_home $argLine"
  }
  "rotation-hotkeys" {
    if ($argLine -notin @("keyboard", "volume", "auto")) { throw "Usage: .\coverhack.ps1 rotation-hotkeys keyboard|volume|auto (auto is driven by the CoverHack app service)" }
    Invoke-Adb shell "sh $remoteDir/ctl.sh rotation_hotkeys $argLine"
  }
  "niagara" {
    if ($argLine -notin @("on", "off")) { throw "Usage: .\coverhack.ps1 niagara on|off" }
    Invoke-Adb shell "sh $remoteDir/ctl.sh niagara $argLine"
  }
  "allow-curated" {
    $installed = @(Get-InstalledPackages)
    $launch = @(Get-LaunchablePackages)
    $extraFile = Join-Path $devDir "allow_extra.txt"
    $extras = @()
    if (Test-Path $extraFile) {
      $extras = @(Get-Content $extraFile | ForEach-Object { $_.Trim() } | Where-Object { $_ -and -not $_.StartsWith('#') })
    }
    $excl = @(Get-ExcludedPackages)
    $all = @($launch + $extras | Where-Object { $installed -contains $_ -and $excl -notcontains $_ } | Sort-Object -Unique)
    if ($all.Count -gt 280) { throw "Curated list has $($all.Count) entries (limit 280 for MultiStar's 288-icon widget budget). Trim daemon/allow_extra.txt." }
    $n = Write-MultiStarPackages $all
    # curated list is small enough for MultiStar's widget: remove guard marker and re-enable MultiStar
    Invoke-Adb shell "rm -f $remoteDir/full_allow_list; pm enable --user 0 com.samsung.android.multistar" | Out-Null
    Write-Host "Curated mode: $n packages allowed ($($launch.Count) launchable + $($all.Count - $launch.Count) extras; $n/288 MultiStar icon budget). MultiStar re-enabled."
  }
  "allow-add" {
    if (-not $argLine) { throw "Usage: .\coverhack.ps1 allow-add pkg1 [pkg2 ...]" }
    $installed = @(Get-InstalledPackages)
    $cur = @(Get-CurrentAllowList)
    if ($cur.Count -gt 288) { throw "Current list has $($cur.Count) entries (full allow-all-apps mode). Run .\coverhack.ps1 allow-curated first." }
    $add = @($argLine -split '\s+' | Where-Object { $_ })
    $missing = @($add | Where-Object { $installed -notcontains $_ })
    if ($missing.Count -gt 0) { throw "Not installed on the phone: $($missing -join ', ')" }
    $excl = @(Get-ExcludedPackages)
    $blocked = @($add | Where-Object { $excl -contains $_ })
    if ($blocked.Count -gt 0) { throw "Kept out of the cover allow list (default HOME launcher / daemon/allow_exclude.txt): $($blocked -join ', ') (HOME launchers trigger the system_server HOME-launch redirect/crash)." }
    $new = @($cur + $add | Sort-Object -Unique)
    if ($new.Count -gt 280) { throw "Adding these would make $($new.Count) entries; limit is 280 (RemoteViews widget cap is 288 icons). Remove some with allow-remove first." }
    $n = Write-MultiStarPackages $new
    Invoke-Adb shell "rm -f $remoteDir/full_allow_list; pm enable --user 0 com.samsung.android.multistar" | Out-Null
    Write-Host "Added. Allow list now has $n packages ($n/288 MultiStar icon budget). MultiStar enabled."
  }
  "allow-remove" {
    if (-not $argLine) { throw "Usage: .\coverhack.ps1 allow-remove pkg1 [pkg2 ...]" }
    $cur = @(Get-CurrentAllowList)
    $rm = @($argLine -split '\s+' | Where-Object { $_ })
    $new = @($cur | Where-Object { $rm -notcontains $_ })
    $n = Write-MultiStarPackages $new
    Write-Host "Removed. Allow list now has $n packages ($n/288 MultiStar icon budget)."
  }
  "app-density" {
    if (-not $argLine) { throw "Usage: .\coverhack.ps1 app-density <dpi> | default" }
    $arg = $argLine.ToLower()
    $f = Join-Path $devDir "app_density.txt"
    $cur = @(Get-CurrentAllowList)
    if ($arg -in @("default", "reset", "off", "-1")) {
      Remove-Item -Force $f -ErrorAction SilentlyContinue
      Write-CoverPolicyList $cur
      Write-Host "Cover app density reset to native 340 dpi for $($cur.Count) allowed packages (SystemUI always stays at 340 dpi)."
    } else {
      $dpi = 0
      if (-not [int]::TryParse($arg, [ref]$dpi) -or $dpi -lt 200 -or $dpi -gt 560) { throw "app-density expects an integer between 200 and 560, or 'default'." }
      Set-Content -Path $f -Value "$dpi" -Encoding ascii
      Write-CoverPolicyList $cur
      $effect = if ($dpi -lt 340) { "smaller UI / more content" } elseif ($dpi -gt 340) { "bigger UI / less content" } else { "stock size" }
      Write-Host "Cover apps set to $dpi dpi ($effect) for $($cur.Count) allowed packages: renders at native 748x720 pixels (no downscaling, stays sharp); SystemUI cover home/lock screen stays at 340 dpi."
      Write-Host "Reopen apps already running on the cover screen (or swipe them from Recents) to apply the new density."
    }
  }
  "allow-list" {
    $launch = @(Get-LaunchablePackages)
    $cur = @(Get-CurrentAllowList)
    $extras = @($cur | Where-Object { $launch -notcontains $_ } | Sort-Object)
    Write-Host "Total allowed: $($cur.Count) packages (MultiStar icon budget 288; full list mode disables MultiStar)"
    Write-Host "Launchable: $(@($cur | Where-Object { $launch -contains $_ }).Count)   Non-launcher extras: $($extras.Count)"
    if ($extras.Count -gt 0) { Write-Host "Non-launcher extras:"; $extras | ForEach-Object { Write-Host "  $_" } }
  }
  "allow-all-apps" {
    $excl = @(Get-ExcludedPackages)
    $all = @(Get-InstalledPackages | Where-Object { $excl -notcontains $_ })
    $n = Write-MultiStarPackages $all
    # MultiStar's own cover widget renders one 120x120 icon per list entry into a RemoteViews
    # grid; RemoteViews caps bitmap memory at 16,588,800 bytes (=288 icons), so with the full
    # list MultiStar crashes. system_server still reads the allow list from Settings.Secure
    # without the MultiStar app running, so keep the package disabled while the full list is on.
    Invoke-Adb shell 'pm disable-user --user 0 com.samsung.android.multistar' | Out-Null
    # daemon guard: if MultiStar gets re-enabled while this marker exists, coverhackd disables it again
    Invoke-Adb shell "touch $remoteDir/full_allow_list" | Out-Null
    Write-Host "Full mode: $n installed packages allowed. MultiStar disabled + guarded (its widget cannot render >288 icons)."
    Write-Host "Use .\coverhack.ps1 allow-curated to go back to the curated list and re-enable MultiStar."
  }
  "nav-gesture" {
    Invoke-Adb shell "sh $remoteDir/ctl.sh nav gesture"
  }
  "nav-buttons" {
    Invoke-Adb shell "sh $remoteDir/ctl.sh nav buttons"
  }
  "taskbar-off" {
    Invoke-Adb shell "sh $remoteDir/coverhack.sh taskbar off"
  }
  "taskbar-on" {
    Invoke-Adb shell "sh $remoteDir/coverhack.sh taskbar on"
  }
  "keyboard-off" {
    Invoke-Adb shell "sh $remoteDir/coverhack.sh keyboard off"
  }
  "keyboard-on" {
    Invoke-Adb shell "sh $remoteDir/coverhack.sh keyboard on"
  }
  { $_ -in @("rotate", "rotate_ccw", "reset") } {
    if ($cmd -eq "rotate" -and $argLine) {
    Invoke-Adb shell "sh $remoteDir/ctl.sh rotate $argLine"
    } else {
    Invoke-Adb shell "sh $remoteDir/ctl.sh $cmd"
    }
  }
  { $_ -in @("rotate+", "rotate-", "launch") } {
    Invoke-Adb shell "sh $remoteDir/coverhack.sh $cmd $argLine"
  }
  "help" {
    Get-Help $MyInvocation.MyCommand.Path -Detailed | Out-String | Write-Host
  }
  default {
    throw "Unknown command '$Command'. Use: install | start | stop | restart | status | log | recents [on|off] | recents-trigger on|off | launcher | launcher-set pkg/act | launcher-get | auto-launcher on|off | rotation-hotkeys keyboard|volume | niagara on|off | allow-curated | allow-add pkg... | allow-remove pkg... | allow-list | app-density <dpi|default> | allow-all-apps | nav-gesture | nav-buttons | taskbar-off | taskbar-on | keyboard-off | keyboard-on | rotate [0-3] | rotate+ | rotate- | reset | launch pkg/act"
  }
}
