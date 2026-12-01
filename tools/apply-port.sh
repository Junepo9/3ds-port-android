#!/usr/bin/env bash
# Put the 3DS PORT front end into the native core's Android project.
#
#   bash tools/apply-port.sh core/azahar
#
# Copies port/PortActivity.kt into the app's sources, makes it the launcher activity, gives the
# app its own package name, stops the core from aborting when a new setting has no Android
# default, and gives the app our own launcher icon. Idempotent: running it twice changes nothing
# the second time.
set -euo pipefail

core="${1:?usage: apply-port.sh <path-to-core-checkout>}"
root="$(cd "$(dirname "$0")/.." && pwd)"
app="$core/src/android/app/src/main"

[ -d "$app" ] || { echo "not an Azahar checkout: $core" >&2; exit 1; }

dest="$app/java/com/junepo9/ports3ds"
mkdir -p "$dest"
cp "$root"/port/*.kt "$dest/"
echo "copied $(ls "$root"/port/*.kt | wc -l) port source file(s) into $dest"

# The launcher icon: our smiley, drawn by tools/make-icon.py here so the repo stays text-only.
if [ -f "$root/tools/make-icon.py" ]; then
    ( cd "$root" && python3 tools/make-icon.py >/dev/null )
fi
if [ -d "$root/port/res" ]; then
    cp -R "$root"/port/res/. "$app/res/"
    echo "copied the 3DS PORT launcher icon into $app/res"
fi

python3 - "$app/AndroidManifest.xml" "$app/../../build.gradle.kts" "$core" <<'PY'
import sys, os

manifest_path, gradle_path, core_root = sys.argv[1], sys.argv[2], sys.argv[3]

# --- manifest: our activity becomes the launcher
manifest = open(manifest_path).read()

# Our own launcher icon, whatever the core ships (it defaults to Azahar's).
if "@mipmap/ic_launcher_smiley" in manifest:
    print("manifest icon already patched: smiley")
elif 'android:icon="@mipmap/ic_launcher"' in manifest:
    manifest = manifest.replace('android:icon="@mipmap/ic_launcher"',
                                'android:icon="@mipmap/ic_launcher_smiley"', 1)
    open(manifest_path, "w").write(manifest)
    print("manifest icon patched: smiley launcher icon")
else:
    print("manifest icon: no @mipmap/ic_launcher reference; leaving the core icon")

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

# --- core: do not abort when a new setting has no Android default
# Config::Reload() validates every setting key against jni/default_ini.h and ASSERT_MSG()s on any
# key that is neither declared nor whitelisted, which kills the process (SIGILL) on first launch
# and on every boot. That happens whenever upstream adds a setting without updating that template
# (e.g. enable_dsp_lle_jit, 2026-11-29). The C++ default in settings.h is valid; default_ini.h is
# only the settings-screen template. Log the gap instead of dying.
config_cpp = os.path.join(core_root, "src/android/app/src/main/jni/config.cpp")
config = open(config_cpp).read()

assert_block = """            ASSERT_MSG(false,
                       "Validation of default config content (jni/default_ini.h) failed: Missing "
                       "declaration for key '{}'",
                       *key);"""
benign_block = """            LOG_WARNING(Config,
                        "Default config has no entry for key '{}'; using the built-in default",
                        *key);"""

if benign_block in config:
    print("config.cpp already patched: missing default keys are warnings")
elif assert_block in config:
    open(config_cpp, "w").write(config.replace(assert_block, benign_block, 1))
    print("config.cpp patched: a setting without an Android default no longer aborts the core")
else:
    sys.exit("could not find the default-config assertion in config.cpp; upstream changed it")

# --- core: actually tell the core where its user directory is
# FileUtil::SetCurrentDir() only chdir()s; it never records the directory as the user path. With no
# user path, FileUtil::SetUserPath() falls back to "/" on Android (see file_util.cpp), so config/,
# log/, shader/, sysdata/ and sdmc/ all resolve against the read-only filesystem root. The result:
# no azahar_log.txt, no config.ini, no disk shader cache and no system files — a boot can fail
# with nothing at all to read, which is exactly what happened on the phone.
native_cpp = os.path.join(core_root, "src/android/app/src/main/jni/native.cpp")
native = open(native_cpp).read()

old_set_dir = """                                                              jstring j_directory) {
    FileUtil::SetCurrentDir(GetJString(env, j_directory));
}"""
new_set_dir = """                                                              jstring j_directory) {
    const std::string directory = GetJString(env, j_directory);
    FileUtil::SetCurrentDir(directory);
    // 3DS PORT: also record it as the user path. SetCurrentDir only chdir()s, so without this
    // every user subdirectory (config, log, shader, sysdata, sdmc) resolves against "/" on
    // Android, where the app cannot write.
    FileUtil::SetUserPath(directory);
}"""

if "FileUtil::SetUserPath(directory);" in native:
    print("native.cpp already patched: user directory is recorded")
elif old_set_dir in native:
    open(native_cpp, "w").write(native.replace(old_set_dir, new_set_dir, 1))
    print("native.cpp patched: the core's user directory is recorded, not just chdir'd to")
else:
    sys.exit("could not find setUserDirectory in native.cpp; upstream changed it")

# SetUserPath() populates the first run of paths with emplace(), which never overwrites. If the
# core touched a path before our directory arrived, that first-run "/log" would stick, so let a
# later SetUserPath() replace what is already there.
file_util_cpp = os.path.join(core_root, "src/common/file_util.cpp")
file_util = open(file_util_cpp).read()
if "g_paths.insert_or_assign(UserPath::" in file_util:
    print("file_util.cpp already patched: user paths can be replaced")
else:
    assignments = file_util.count("g_paths.emplace(UserPath::")
    if assignments < 10:
        sys.exit(f"only {assignments} user paths found in file_util.cpp; upstream changed it")
    open(file_util_cpp, "w").write(
        file_util.replace("g_paths.emplace(UserPath::", "g_paths.insert_or_assign(UserPath::"))
    print(f"file_util.cpp patched: {assignments} user paths can now be replaced")

# --- manifest: a 3DS game plus the JIT needs more than the default heap
manifest = open(manifest_path).read()
if 'android:largeHeap="true"' in manifest:
    print("manifest already patched: large heap")
else:
    patched = manifest.replace("<application", '<application\n        android:largeHeap="true"', 1)
    if patched == manifest:
        sys.exit("could not find <application in AndroidManifest.xml")
    open(manifest_path, "w").write(patched)
    print("manifest patched: large heap for the emulated 3DS memory")
PY


# --- core: stop SetUserPath() from using a dangling reference
# SetUserPath() takes `std::string& user_path = g_paths[UserPath::UserDir];` and then calls
# g_paths.insert_or_assign(...), which can rehash the map and invalidate that reference. Every
# later line that reads `user_path` (SDMC/NAND/sysdata/log/shader/...) is then undefined
# behaviour, so on Android the log dir ended up empty and azahar_log.txt was never created.
# Keep `user_path` as a value and write UserDir back explicitly.
python3 - "$core" <<'PY'
import sys, os
core_root = sys.argv[1]
file_util_cpp = os.path.join(core_root, "src/common/file_util.cpp")
src = open(file_util_cpp).read()
old_ref = "    std::string& user_path = g_paths[UserPath::UserDir];"
new_ref = "    std::string user_path = g_paths[UserPath::UserDir];"
if old_ref in src:
    src = src.replace(old_ref, new_ref, 1)
    print("file_util.cpp patched: user_path is no longer a dangling reference")
elif new_ref not in src:
    sys.exit("could not find the user_path reference in file_util.cpp")
else:
    print("file_util.cpp already patched: user_path is a value")
old_sdm = "    g_paths.insert_or_assign(UserPath::SDMCDir, user_path + SDMC_DIR DIR_SEP);"
new_sdm = "    g_paths.insert_or_assign(UserPath::UserDir, user_path);\n" + old_sdm
if "g_paths.insert_or_assign(UserPath::UserDir, user_path);" not in src:
    if old_sdm not in src:
        sys.exit("could not find the SDMC path line in file_util.cpp")
    src = src.replace(old_sdm, new_sdm, 1)
    print("file_util.cpp patched: UserDir is written back after the map inserts")
else:
    print("file_util.cpp already patched: UserDir is written back")
open(file_util_cpp, "w").write(src)
PY
# --- core: do not stall a single-screen boot waiting for a secondary surface
python3 - "$core" <<'PY2'
import sys, os
core_root = sys.argv[1]
native_cpp = os.path.join(core_root, "src/android/app/src/main/jni/native.cpp")
src = open(native_cpp).read()
old_wait = "    surface_cv.wait_for(surface_lock, std::chrono::seconds(2),\n                        [] { return s_secondary_surface != nullptr; });"
new_wait = ("    // 3DS PORT: single screen, so never stall boot for a secondary surface.\n"
            "    surface_cv.wait_for(surface_lock, std::chrono::milliseconds(0),\n"
            "                        [] { return s_secondary_surface != nullptr; });")
if old_wait in src:
    open(native_cpp, "w").write(src.replace(old_wait, new_wait, 1))
    print("native.cpp patched: no 2s wait for a secondary surface")
elif new_wait in src:
    print("native.cpp already patched: no wait for a secondary surface")
else:
    print("native.cpp: secondary-surface wait not found; leaving it")
PY2

# --- core: do not build a secondary window from a null surface
# 3DS PORT is a single-surface app: it never calls secondarySurfaceChanged(), so s_secondary_surface
# stays null. RunCitra() was still constructing an EmuWindow_Android_* with that null surface, which
# logged "surface is nullptr" but left a non-null window pointer. SwapBuffers() then treated that
# pointer as live, called GetFramebufferLayout() on a 0x0 window and built a PresentWindow on a null
# surface, which aborted the boot in a few milliseconds with nothing useful in the log.
# Only create the secondary window when a real secondary surface exists; otherwise pass nullptr,
# which every renderer already guards with `if (secondary_window)`.
python3 - "$core" <<'PY3'
import sys, os, re
core_root = sys.argv[1]
native_cpp = os.path.join(core_root, "src/android/app/src/main/jni/native.cpp")
src = open(native_cpp).read()

# OpenGL branch
old_gl = """        secondary_window = std::make_unique<EmuWindow_Android_OpenGL>(system, s_secondary_surface,
                                                                      true, shared_context);"""
new_gl = """        if (s_secondary_surface) {
            secondary_window = std::make_unique<EmuWindow_Android_OpenGL>(system, s_secondary_surface,
                                                                          true, shared_context);
        }"""
# Vulkan branch
old_vk = """        secondary_window =
            std::make_unique<EmuWindow_Android_Vulkan>(s_secondary_surface, vulkan_library, true);"""
new_vk = """        if (s_secondary_surface) {
            secondary_window =
                std::make_unique<EmuWindow_Android_Vulkan>(s_secondary_surface, vulkan_library, true);
        }"""
# default OpenGL branch (same pattern as the OpenGL case)
old_gl2 = """        secondary_window = std::make_unique<EmuWindow_Android_OpenGL>(system, s_secondary_surface,
                                                                      true, shared_context);"""

changed = 0
for old, new in ((old_gl, new_gl), (old_vk, new_vk)):
    if old in src:
        src = src.replace(old, new)
        changed += 1
open(native_cpp, "w").write(src)
print(f"native.cpp patched: {changed} secondary-window creation(s) made conditional")
PY3

echo "port applied to $core"
