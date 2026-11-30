#!/usr/bin/env bash
# Put the 3DS PORT front end into the native core's Android project.
#
#   bash tools/apply-port.sh core/azahar
#
# Copies port/PortActivity.kt into the app's sources, makes it the launcher activity, gives the
# app its own package name, and keeps the core's Android default config in sync with its setting
# keys. Idempotent: running it twice changes nothing the second time.
set -euo pipefail

core="${1:?usage: apply-port.sh <path-to-core-checkout>}"
root="$(cd "$(dirname "$0")/.." && pwd)"
app="$core/src/android/app/src/main"

[ -d "$app" ] || { echo "not an Azahar checkout: $core" >&2; exit 1; }

dest="$app/java/com/junepo9/ports3ds"
mkdir -p "$dest"
cp "$root"/port/*.kt "$dest/"
echo "copied $(ls "$root"/port/*.kt | wc -l) port source file(s) into $dest"

python3 - "$app/AndroidManifest.xml" "$app/../../build.gradle.kts" "$core" <<'PY'
import sys, os, re

manifest_path, gradle_path, core_root = sys.argv[1], sys.argv[2], sys.argv[3]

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

# --- core: keep the Android default config in sync with the setting keys
# Upstream generates the key list in CMakeModules/GenerateSettingKeys.cmake and validates it
# against jni/default_ini.h at runtime: a key that is neither declared nor whitelisted aborts the
# process inside Config::Reload(). New upstream settings regularly forget the Android default
# (e.g. enable_dsp_lle_jit on 2026-11-29), which crashes the app on first launch. Work out the
# authoritative key list and whitelist anything missing, instead of hardcoding one fix.
keys_cmake = os.path.join(core_root, "CMakeModules/GenerateSettingKeys.cmake")
ini_path = os.path.join(core_root, "src/android/app/src/main/jni/default_ini.h")

if os.path.exists(keys_cmake):
    listed = re.findall(r'^\s*"([a-z0-9_]+)"\s*$', open(keys_cmake).read(), re.MULTILINE)

    # The CMake file also names JNI/UI fields that are not Settings::Keys constants; only keep
    # the names that the C++ side actually uses as a key, otherwise the array would not compile.
    used = set()
    common = os.path.join(core_root, "src/common")
    for dirpath, _, filenames in os.walk(common):
        for filename in filenames:
            if filename.endswith((".h", ".cpp")):
                try:
                    used |= set(re.findall(r"Keys::(\w+)",
                                           open(os.path.join(dirpath, filename),
                                                errors="ignore").read()))
                except OSError:
                    pass
    keys = [k for k in listed if k in used]
    ini = open(ini_path).read()

    omitted_start = ini.index("android_config_omitted_keys = {")
    omitted_end = ini.index("};", omitted_start)
    omitted = set(re.findall(r"Settings::Keys::(\w+)", ini[omitted_start:omitted_end]))

    declared = set(re.findall(r"DECLARE_KEY\((\w+)\)", ini))
    # Keys that appear literally in the default content (macros expand to `key =`).
    declared |= {k for k in keys if re.search(r"\b" + re.escape(k) + r"\s*=", ini)}

    missing = [k for k in keys if k not in declared and k not in omitted]
    if missing:
        insert = "".join("    Settings::Keys::%s, // no Android default yet\n" % k for k in missing)
        ini = ini[:omitted_end] + insert + ini[omitted_end:]
        open(ini_path, "w").write(ini)
        print("default_ini.h: whitelisted %d key(s) upstream left out: %s" % (len(missing), ", ".join(missing)))
    else:
        print("default_ini.h: every setting key is accounted for")
PY

echo "port applied to $core"
