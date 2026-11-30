# 3DS on Android — native port (Android 10+)

A real 3DS emulator core, running natively on Android 10 and newer, built as a fork of an
emulator that already works — not written from zero.

**Status:** the installable **0.1 shell APK** is built from this repo (`app/`). It has a working
input layer and cartridge-header inspection. It does **not** contain an emulator core, so it
cannot boot a game yet. See [ROADMAP.md](ROADMAP.md) and
[docs/TECHNICAL-REALITY.md](docs/TECHNICAL-REALITY.md).

## The three claims

| Claim | Verdict |
| --- | --- |
| A 3DS emulator can run natively on Android 10 | **Yes.** It already exists in open source. |
| Full ahead-of-time translation is the way | **No.** 3DS games load, relocate and patch their own code while running. A warmed-up block cache gets most of the benefit. |
| "100X performance" | **No.** 100x is the gap between a bare interpreter and a JIT, and current emulators already use JITs. The remaining win is a few percent plus smoother frame pacing. |

## Why a fork

Emulating a 3DS needs ARM9/ARM11 cores, a PICA200 GPU decoder and shaders, the DSP, NCSD/NCCH/CIA
handling, and HLE for the 3DS OS services games call. That is a million-plus lines and roughly a
decade of team work (Citra 2013 → Lime3DS → Azahar). The project is: take a proven GPL-3.0 core,
make it first-class on Android 10 devices, and measure the result honestly.

## Build the 0.1 shell

Needs JDK 17 and Android build-tools 34 + platform android-34. No Gradle, no AndroidX.

```bash
bash build.sh        # writes build/3ds-port-0.1-shell.apk
```

Set `ANDROID_SDK_ROOT` and `JAVA_HOME` if your SDK is not at `~/tools/android-sdk` / `~/tools/jdk`.

The build runs aapt2, javac, d8, zipalign and apksigner, then verifies the signature.

## What the shell does today

- Opens a system file picker (SAF) and keeps read access to the chosen file.
- Identifies NCSD cartridge images, bare NCCH partitions and likely CIA packages, and reads the
  product code and program ID from the NCCH header.
- Shows a black viewport with live multi-touch controls: D-pad, A/B/X/Y, L/R, Select/Start, with
  haptic feedback and the last input drawn on screen.
- Prints a device report (SoC, ABI, cores, RAM, GLES version, Vulkan) for the M1 device matrix.

## What it does not do

Render anything, run any 3DS code, or boot a game. That needs the core, which is milestones
M0–M2 in the roadmap.

## Legal

Upstream is **GPL-3.0-or-later**; any fork stays GPL-3.0-or-later. No ROMs, keys, firmware or
circumvention tooling. Dump your own cartridges.
