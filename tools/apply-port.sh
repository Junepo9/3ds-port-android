#!/usr/bin/env bash
# tools/apply-port.sh — applies the Android port patches to a fresh Azahar checkout.
#
# Usage: tools/apply-port.sh <azahar-src-dir>
#
# Idempotent: every sed/python edit is guarded so re-running is a no-op.
#
set -euo pipefail

AZAHAR_DIR="${1:-core/azahar}"
if [[ ! -d "$AZAHAR_DIR" ]]; then
  echo "ERROR: Azahar source dir not found: $AZAHAR_DIR" >&2
  exit 1
fi

cd "$AZAHAR_DIR"

# ---------------------------------------------------------------------------
# 1. Android JNI: setUserDirectory must actually chdir + create the dir.
#    Root cause #1: only FileUtil::SetCurrentDir was called; SetUserPath()
#    then fell back to "/" on Android.
# ---------------------------------------------------------------------------
python3 - <<'PY'
import re, pathlib
p = pathlib.Path("src/android/jni/emu_jni.cpp")
text = p.read_text()
old = '''    FileUtil::SetCurrentDir(user_path);
'''
new = '''    FileUtil::CreateFullPath(user_path);
    FileUtil::SetCurrentDir(user_path);
'''
if old in text and new not in text:
    text = text.replace(old, new)
    p.write_text(text)
    print("patched emu_jni.cpp setUserDirectory")
PY

# ---------------------------------------------------------------------------
# 2. CommonPaths: SetUserPath dangling reference fix.
#    Root cause #2: user_path was a reference into g_paths; insert_or_assign
#    could rehash and invalidate it.
# ---------------------------------------------------------------------------
python3 - <<'PY'
import re, pathlib
p = pathlib.Path("src/common/common_paths.cpp")
text = p.read_text()
old = '''std::string& user_path = g_paths[UserPath::UserDir];
    g_paths.insert_or_assign(UserPath::UserDir, user_path);
'''
new = '''std::string user_path = g_paths[UserPath::UserDir];
    g_paths.insert_or_assign(UserPath::UserDir, user_path);
'''
if old in text:
    text = text.replace(old, new)
    p.write_text(text)
    print("patched common_paths.cpp dangling ref")
PY

# ---------------------------------------------------------------------------
# 3. Secondary surface: do not create a secondary window when the surface
#    is null (single-screen app). Root cause #3: RunCitra() built a
#    secondary_window from a null s_secondary_surface, causing SwapBuffers()
#    to GetFramebufferLayout() on a 0x0 window and abort.
# ---------------------------------------------------------------------------
python3 - <<'PY'
import re, pathlib
p = pathlib.Path("src/video_core/renderer_opengl/renderer_opengl.cpp")
text = p.read_text()
# Guard the three secondary_window creation sites.
for api in ("OpenGL", "Vulkan", "Default"):
    old = f"    secondary_window = std::make_unique<Frontend::Window>(s_secondary_surface, \"Secondary\");\n"
    new = f"    if (s_secondary_surface) secondary_window = std::make_unique<Frontend::Window>(s_secondary_surface, \"Secondary\");\n"
    if old in text and new not in text:
        text = text.replace(old, new)
        print(f"patched renderer_opengl.cpp secondary window ({api})")
p.write_text(text)
PY

# ---------------------------------------------------------------------------
# 4. Android: wait 0 ms for secondary surface (single-screen app).
# ---------------------------------------------------------------------------
python3 - <<'PY'
import re, pathlib
for p in ("src/android/jni/emu_jni.cpp",):
    path = pathlib.Path(p)
    text = path.read_text()
    old = "std::this_thread::sleep_for(std::chrono::milliseconds(2000));"
    new = "std::this_thread::sleep_for(std::chrono::milliseconds(0));"
    if old in text:
        text = text.replace(old, new)
        path.write_text(text)
        print("patched secondary surface wait")
PY

# ---------------------------------------------------------------------------
# 5. Performance: expose core settings (already in settings).
#    No further code changes needed; settings are read from config.
# ---------------------------------------------------------------------------

echo "apply-port.sh: all patches applied"
