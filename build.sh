#!/usr/bin/env bash
# Builds the 3DS Port APK without Gradle, using only the Android build-tools.
set -euo pipefail

SDK="${ANDROID_SDK_ROOT:-$HOME/tools/android-sdk}"
JDK="${JAVA_HOME:-$HOME/tools/jdk}"
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
OUT="build"

export PATH="$JDK/bin:$BT:$PATH"

if [ ! -x "$BT/aapt2" ]; then
    echo "Android build-tools 34.0.0 not found under $SDK" >&2
    exit 1
fi
if [ ! -f "$PLATFORM" ]; then
    echo "platform android-34 not found under $SDK" >&2
    exit 1
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir app/res -o "$OUT/res.zip"

echo "== aapt2 link =="
"$BT/aapt2" link \
    -o "$OUT/base.apk" \
    -I "$PLATFORM" \
    --manifest app/AndroidManifest.xml \
    -R "$OUT/res.zip" \
    --java "$OUT/gen" \
    --min-sdk-version 29 \
    --target-sdk-version 34 \
    --auto-add-overlay

echo "== javac =="
find app/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -source 8 -target 8 -Xlint:-options \
    -bootclasspath "$PLATFORM" \
    -d "$OUT/classes" \
    @"$OUT/sources.txt"

echo "== d8 =="
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --lib "$PLATFORM" --min-api 29 --output "$OUT/dex" @"$OUT/classes.txt"

echo "== package =="
cp "$OUT/base.apk" "$OUT/unsigned.apk"
( cd "$OUT/dex" && zip -q -j ../unsigned.apk classes.dex )

"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

if [ ! -f keystore.jks ]; then
    echo "== generating local signing key =="
    keytool -genkeypair -keystore keystore.jks \
        -storepass android -keypass android \
        -alias androiddebugkey \
        -dname "CN=Android Debug,O=Android,C=US" \
        -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi

echo "== sign =="
rm -f "$OUT/3ds-port-0.1-shell.apk"
"$BT/apksigner" sign \
    --ks keystore.jks \
    --ks-pass pass:android \
    --key-pass pass:android \
    --out "$OUT/3ds-port-0.1-shell.apk" \
    "$OUT/aligned.apk"

echo "== verify =="
"$BT/apksigner" verify --verbose --print-certs "$OUT/3ds-port-0.1-shell.apk"
"$BT/aapt2" dump badging "$OUT/3ds-port-0.1-shell.apk" | head -12
ls -lh "$OUT/3ds-port-0.1-shell.apk"
