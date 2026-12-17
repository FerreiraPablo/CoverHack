#!/usr/bin/env bash
# Builds KeyboardGuard.apk using only the Android SDK command line tools (no Gradle).
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-/opt/android-sdk}"
AJ="$SDK/platforms/android-37.2/android.jar"
BT="$SDK/build-tools/37.0.0"

rm -rf build
mkdir -p build/gen build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
    -R build/res.zip --java build/gen --auto-add-overlay

javac --release 11 -cp "$AJ" -d build/classes $(find src build/gen -name '*.java')

"$BT/d8" --lib "$AJ" --output build/dex $(find build/classes -name '*.class')

cp build/base.apk build/app-unsigned.apk
python3 - <<'EOF'
import zipfile
with zipfile.ZipFile('build/app-unsigned.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex', 'classes.dex')
EOF

"$BT/zipalign" -f -p 4 build/app-unsigned.apk build/app-aligned.apk

if [ ! -f debug.keystore ]; then
    keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out KeyboardGuard.apk build/app-aligned.apk

echo "Built $(pwd)/KeyboardGuard.apk"
