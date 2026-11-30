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

## Get the native APK

Actions → **Native core (Azahar fork)** → **Run workflow** → the run page → Artifacts →
`azahar-native-apk`. The APK is signed, ARM64, Android 10+.

That APK is the forked core compiled by the NDK. It boots your own dumped cartridge image and
plays it — with Azahar's own front end, because that is what the core comes attached to. The
3DS PORT app in `app/` is still the separate Java shell with the loader; merging these two front
ends is the next milestone, not something this pin does by itself.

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
is byte-identical to `azahar-emu/azahar@3625aa00`.
