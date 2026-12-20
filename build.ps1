#requires -Version 5.1
# Builds CoverHack.apk using only the Android SDK command line tools (no Gradle).
param(
  [string]$AndroidSdk = $(if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" })
)

$ErrorActionPreference = "Stop"
Set-Location (Split-Path -Parent $MyInvocation.MyCommand.Path)

if (-not (Test-Path $AndroidSdk)) { throw "Android SDK not found at $AndroidSdk (pass -AndroidSdk <path>)." }

$platform = Get-ChildItem (Join-Path $AndroidSdk "platforms") -Directory |
  Where-Object { Test-Path (Join-Path $_.FullName "android.jar") } |
  Sort-Object Name -Descending | Select-Object -First 1
if (-not $platform) { throw "No Android platform with android.jar found under $AndroidSdk\platforms." }
$androidJar = Join-Path $platform.FullName "android.jar"

$buildTools = Get-ChildItem (Join-Path $AndroidSdk "build-tools") -Directory |
  Sort-Object { try { [version]($_.Name -replace '[^0-9.].*$','') } catch { [version]"0.0" } } -Descending |
  Select-Object -First 1
if (-not $buildTools) { throw "No Android build-tools found under $AndroidSdk\build-tools." }
$bt = $buildTools.FullName

$daemonDir = Join-Path (Get-Location) "legacy\daemon"
$shizukuJar = Join-Path (Get-Location) "libs\shizuku-api.jar"

Write-Host "SDK platform: $($platform.Name)"
Write-Host "Build tools:  $($buildTools.Name)"

if (Test-Path build) { Remove-Item -Recurse -Force build }
New-Item -ItemType Directory -Force build\gen, build\classes, build\dex, build\assets | Out-Null

# Bundle the daemon + helper scripts from ../daemon so there is a single source of truth.
$assets = @("coverhackd", "start.sh", "stop.sh", "ctl.sh", "coverhack.sh", "allow_extra.txt", "allow_exclude.txt")
foreach ($name in $assets) {
  $src = Join-Path $daemonDir $name
  if (-not (Test-Path $src)) { throw "Missing daemon asset: $src" }
  Copy-Item $src (Join-Path build\assets $name) -Force
}

& "$bt\aapt2.exe" compile --dir res -o build\res.zip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
& "$bt\aapt2.exe" link -o build\base.apk -I $androidJar --manifest AndroidManifest.xml `
  -R build\res.zip -A build\assets --java build\gen --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

& "$bt\aidl.exe" --lang=java -Iaidl -o build\gen aidl\com\ferreirapablo\coverhack\ICoverHackService.aidl
if ($LASTEXITCODE -ne 0) { throw "aidl failed" }

$javaFiles = @(Get-ChildItem src, build\gen -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& javac --release 11 -cp "$androidJar;$shizukuJar" -d build\classes $javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$classFiles = @(Get-ChildItem build\classes -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& "$bt\d8.bat" --release --lib $androidJar --min-api 29 --output build\dex $classFiles $shizukuJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Copy-Item build\base.apk build\app-unsigned.apk -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Join-Path (Get-Location) "build\app-unsigned.apk"), "Update")
try {
  $entry = $zip.GetEntry("classes.dex")
  if ($entry) { $entry.Delete() }
  [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
    $zip, (Join-Path (Get-Location) "build\dex\classes.dex"), "classes.dex",
    [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
} finally { $zip.Dispose() }

& "$bt\zipalign.exe" -f -p 4 build\app-unsigned.apk build\app-aligned.apk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$keystorePath = if ($env:COVERHACK_KEYSTORE) { $env:COVERHACK_KEYSTORE } else { "debug.keystore" }
$keystorePass = if ($env:COVERHACK_KEYSTORE_PASS) { $env:COVERHACK_KEYSTORE_PASS } else { "android" }
$keyAlias = if ($env:COVERHACK_KEY_ALIAS) { $env:COVERHACK_KEY_ALIAS } else { "androiddebugkey" }
$keyPass = if ($env:COVERHACK_KEY_PASS) { $env:COVERHACK_KEY_PASS } else { $keystorePass }
if (-not (Test-Path $keystorePath)) {
  if ($keystorePath -ne "debug.keystore") { throw "Keystore not found: $keystorePath" }
  & keytool -genkeypair -keystore $keystorePath -storepass $keystorePass -keypass $keyPass `
    -alias $keyAlias -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=Android Debug,O=Android,C=US" | Out-Null
  if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

& "$bt\apksigner.bat" sign --ks $keystorePath --ks-pass "pass:$keystorePass" --key-pass "pass:$keyPass" `
  --ks-key-alias $keyAlias --out CoverHack.apk build\app-aligned.apk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Write-Host "Built $(Join-Path (Get-Location) 'CoverHack.apk')"
