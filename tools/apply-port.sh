#!/usr/bin/env bash
# Put the 3DS PORT front end into the native core's Android project.
#
#   bash tools/apply-port.sh core/azahar
#
# Copies port/PortActivity.kt into the app's sources and makes it the launcher activity, so the
# built APK opens our screen (viewport + controls) instead of Azahar's game list. Idempotent:
# running it twice changes nothing the second time.
set -euo pipefail

core="${1:?usage: apply-port.sh <path-to-core-checkout>}"
root="$(cd "$(dirname "$0")/.." && pwd)"
app="$core/src/android/app/src/main"

[ -d "$app" ] || { echo "not an Azahar checkout: $core" >&2; exit 1; }

dest="$app/java/com/junepo9/ports3ds"
mkdir -p "$dest"
cp "$root"/port/*.kt "$dest/"
echo "copied $(ls "$root"/port/*.kt | wc -l) port source file(s) into $dest"

python3 - "$app/AndroidManifest.xml" "$app/../../build.gradle.kts" <<'PY'
import sys, re

manifest_path, gradle_path = sys.argv[1], sys.argv[2]

# --- manifest: our activity becomes the launcher
manifest = open(manifest_path).read()
if "com.junepo9.ports3ds.PortActivity" in manifest:
    print("manifest already patched")
else:
    launcher_filter = """            <!-- This intentfilter marks this Activity as the one that gets launched from Home screen. -->
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
                <category android:name="android.intent.category.LEANBACK_LAUNCHER"/>
            </intent-filter>
"""
    if launcher_filter not in manifest:
        sys.exit("could not find Azahar's launcher intent filter; upstream layout changed")
    manifest = manifest.replace(launcher_filter, "", 1)

    our_activity = """        <activity
            android:name="com.junepo9.ports3ds.PortActivity"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden"
            android:exported="true"
            android:launchMode="singleTask"
            android:screenOrientation="userLandscape"
            android:theme="@android:style/Theme.Material.NoActionBar">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>

"""
    anchor = """        <activity
            android:name="org.citra.citra_emu.ui.main.MainActivity\""""
    if anchor not in manifest:
        sys.exit("could not find Azahar's MainActivity to insert next to")
    manifest = manifest.replace(anchor, our_activity + anchor, 1)
    manifest = manifest.replace('android:label="@string/app_name"', 'android:label="3DS PORT"', 1)
    open(manifest_path, "w").write(manifest)
    print("manifest patched: PortActivity is the launcher, label is 3DS PORT")

# --- gradle: give the port its own package name
gradle = open(gradle_path).read()
if 'applicationId = "com.junepo9.ports3ds"' in gradle:
    print("applicationId already patched")
else:
    new = gradle.replace('applicationId = "org.azahar_emu.azahar"',
                         'applicationId = "com.junepo9.ports3ds"', 1)
    if new == gradle:
        sys.exit("could not find applicationId in build.gradle.kts")
    open(gradle_path, "w").write(new)
    print("applicationId patched: com.junepo9.ports3ds")
PY

echo "port applied to $core"
