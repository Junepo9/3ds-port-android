# The native core

This project does not write an emulator core from zero. It forks one that already works:
[Azahar](https://github.com/azahar-emu/azahar) (C++17, originally Citra → Lime3DS → Azahar,
**GPL-3.0-or-later**).

| | |
| --- | --- |
| Upstream | `azahar-emu/azahar` |
| Our fork | `Junepo9/azahar` |
| Pinned commit | see [`AZAHAR_PIN`](AZAHAR_PIN) — today `3625aa00` |
| Language | C++17 + NDK/CMake (compiled to ARM64 machine code, no JVM) |
| License | GPL-3.0-or-later, unchanged |

## What "forked into this repo" means here

A million-line C++ tree is not copied into a Java app repository — that would make every diff
unreadable and every upstream update a merge nightmare. It is pinned, the way a git submodule
pins it: `AZAHAR_PIN` names the fork and the exact commit, `tools/vendor-azahar.sh` materialises
it at `core/azahar/` (git-ignored), and CI checks out that same commit to build.

## Our front end on the native core

`port/PortActivity.kt` is the 3DS PORT screen: a black viewport, our own D-pad, A/B/X/Y,
Select/Start, a game picker and a status line. `tools/apply-port.sh` copies it into the core's
Android project, makes it the launcher activity (label **3DS PORT**, package
`com.junepo9.ports3ds`) and demotes Azahar's game list to a normal screen.

The screen talks to the core the way Azahar's own front end does, through its JNI surface:

```
NativeLibrary.setUserDirectory(dir)   ->  where config.ini, sysdata and saves live
NativeLibrary.createConfigFile()      ->  first-run settings
NativeLibrary.surfaceChanged(surface) ->  hand the core our SurfaceView
NativeLibrary.run(path)               ->  boot the cartridge image
NativeLibrary.onGamePadEvent(...)     ->  our buttons, as touchscreen device input
NativeLibrary.stopEmulation()         ->  leave cleanly
```

A game needs the core's `sysdata` folder (shared font and friends) in
`<app files>/citra/sysdata`. Without it most titles stop at the boot screen, and the core says so
the same way it does in Azahar.

## Get the native APK

Actions → **Native core (Azahar fork)** → **Run workflow** → the run page → Artifacts →
`3ds-port-native-apk`. The APK is signed, ARM64, Android 10+, and opens our screen.

The **Port smoke test** workflow then installs that APK on an Android 10 emulator, launches
`com.junepo9.ports3ds.PortActivity`, and fails unless our screen is the focused activity and the
process is still alive — it uploads the screenshot and the logcat as `port-smoke-evidence`, so a
broken launcher fails CI rather than your phone. It runs automatically after every native build.

What that proves: our screen is the launcher, the forked native core is loaded, and its first-run
setup (`setUserDirectory`, `createConfigFile`, `reloadSettings`) runs without killing the process.
What it does not prove: that a game boots — that needs a real `sysdata` folder and your own
dumped image on a device.

The Java loader app in `app/` is still its own APK (`Build APK` workflow): it parses your
cartridge and reports it, and stays the small, dependency-free shell.

## Build it yourself

```bash
bash tools/vendor-azahar.sh --with-submodules
cd core/azahar/src/android && ./gradlew assembleVanillaRelease
# app/build/outputs/apk/vanilla/release/*.apk
```

Needs JDK 17, Android SDK, NDK `27.3.13750724`, CMake `3.30.3`, ~25 GB disk and a while. CI
installs exactly those versions, so CI is the reference build.

## GPL obligations, kept

- `LICENSE.txt` travels with the source and is never edited.
- Our fork is public and every change we make to it is pushed there.
- The APK artifact is offered together with the source commit that produced it (same run page).
- No binaries without source, no closed additions, no ROMs, keys or firmware.

Upstream's own build files, submodules and notices are untouched at the pinned commit — the pin
is byte-identical to `azahar-emu/azahar@3625aa00`. Everything we change is applied at build time
by `tools/apply-port.sh`, which prints each change, so the delta is readable in one file.

## One upstream bug this port has to work around

`Config::Reload()` asserts that every setting key appears in `jni/default_ini.h`, and an assert
there is fatal — it kills the process on first launch. Upstream added `enable_dsp_lle_jit`
(2026-11-29) without updating that file, so a stock build of that commit aborts before the first
frame. `tools/apply-port.sh` downgrades that one assertion to a log warning: a setting with no
entry in the template simply keeps its C++ default.
