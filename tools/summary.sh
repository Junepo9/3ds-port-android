#!/usr/bin/env bash
# Prints the Markdown shown on the GitHub Actions run page.
set -euo pipefail

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/tools/android-sdk}}"
BT="$SDK/build-tools/34.0.0"
APK="$(ls -1 build/3ds-port-*.apk | head -1)"

# Dump badging once into a variable: piping aapt2 straight into head can kill it with
# SIGPIPE, which pipefail would turn into a failed build.
BADGING="$("$BT/aapt2" dump badging "$APK")"
VERSION="$(printf '%s\n' "$BADGING" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | tail -1)"
PACKAGE="$(printf '%s\n' "$BADGING" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | tail -1)"
MINSDK="$(printf '%s\n' "$BADGING" | sed -n "s/.*sdkVersion:'\([0-9]*\)'.*/\1/p" | tail -1)"
SIZE="$(du -h "$APK" | cut -f1)"
SHA="$(sha256sum "$APK" | cut -d' ' -f1)"

cat <<EOF
## 3DS Port $VERSION

| | |
| --- | --- |
| APK | \`$(basename "$APK")\` (download it from the **Artifacts** section of this run) |
| Package | \`$PACKAGE\` |
| Size | $SIZE |
| Minimum Android | $MINSDK (Android 10) |
| SHA-256 | \`$SHA\` |

### What the core does in this build

- Loader: parses NCSD, NCCH and ExeFS headers from your own file, and lists the \`.code\`
  section, exheader, product code and title ID. Verified by \`tools/test-core.sh\` above.
- Input: the on-screen 3DS pad reports every press.
- Not implemented: ARM11/ARM9 CPU, memory map, PICA200 GPU, DSP audio. Nothing is executed,
  so no game boots yet - the next milestone is the ARM11 interpreter.

No ROMs, decryption keys or firmware are in this repository or in the APK.
EOF
