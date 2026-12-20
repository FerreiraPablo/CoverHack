#!/usr/bin/env bash
# Builds CoverHack.apk using only the Android SDK command line tools (no Gradle).
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK:-${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}}"
if [ ! -d "$SDK" ]; then
  echo "Android SDK not found at $SDK (set ANDROID_SDK)." >&2
  exit 1
fi

AJ=""
for p in $(ls -d "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V); do
  [ -f "$p" ] && AJ="$p"
done
if [ -z "$AJ" ]; then echo "No android.jar found under $SDK/platforms." >&2; exit 1; fi

BT=""
for b in $(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V); do
  [ -d "$b" ] && BT="$b"
done
if [ -z "$BT" ]; then echo "No build-tools found under $SDK/build-tools." >&2; exit 1; fi

DAEMON_DIR="legacy/daemon"
SHIZUKU_JAR="libs/shizuku-api.jar"

rm -rf build
mkdir -p build/gen build/classes build/dex build/assets

for name in coverhackd start.sh stop.sh ctl.sh coverhack.sh allow_extra.txt allow_exclude.txt; do
  if [ ! -f "$DAEMON_DIR/$name" ]; then
    echo "Missing daemon asset: $DAEMON_DIR/$name" >&2
    exit 1
  fi
  cp "$DAEMON_DIR/$name" "build/assets/$name"
done

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
    -R build/res.zip -A build/assets --java build/gen --auto-add-overlay

"$BT/aidl" --lang=java -Iaidl -o build/gen aidl/com/ferreirapablo/coverhack/ICoverHackService.aidl

javac --release 11 -cp "$AJ:$SHIZUKU_JAR" -d build/classes \
    $(find src build/gen -name '*.java')

"$BT/d8" --release --lib "$AJ" --min-api 29 --output build/dex \
    $(find build/classes -name '*.class') "$SHIZUKU_JAR"

cp build/base.apk build/app-unsigned.apk
python3 - <<'EOF'
import zipfile
with zipfile.ZipFile('build/app-unsigned.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex', 'classes.dex')
EOF

"$BT/zipalign" -f -p 4 build/app-unsigned.apk build/app-aligned.apk

KEYSTORE_PATH="${COVERHACK_KEYSTORE:-debug.keystore}"
KEYSTORE_PASS="${COVERHACK_KEYSTORE_PASS:-android}"
KEY_ALIAS="${COVERHACK_KEY_ALIAS:-androiddebugkey}"
KEY_PASS="${COVERHACK_KEY_PASS:-$KEYSTORE_PASS}"

if [ ! -f "$KEYSTORE_PATH" ]; then
    if [ "$KEYSTORE_PATH" != "debug.keystore" ]; then
        echo "Keystore not found: $KEYSTORE_PATH" >&2
        exit 1
    fi
    keytool -genkeypair -keystore "$KEYSTORE_PATH" -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" \
        -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

"$BT/apksigner" sign --ks "$KEYSTORE_PATH" --ks-pass "pass:$KEYSTORE_PASS" \
    --key-pass "pass:$KEY_PASS" --ks-key-alias "$KEY_ALIAS" --out CoverHack.apk build/app-aligned.apk

echo "Built $(pwd)/CoverHack.apk"
