# 3DS on Android — native port (Android 10+)

A real 3DS emulator core, running natively on Android 10 and newer, built as a fork of an
emulator that already works — not written from zero.

**Status:** two tracks, both built by CI in this repo.

1. **The fork — this is the real app.** The native core (Azahar, C++17, GPL-3.0-or-later) is
   forked to [Junepo9/azahar](https://github.com/Junepo9/azahar) and pinned in
   [`core/AZAHAR_PIN`](core/AZAHAR_PIN). The **Native core (Azahar fork)** workflow compiles it
   with the NDK into a signed ARM64 APK whose launcher screen is **ours** — the 3DS PORT screen
   from `port/PortActivity.kt`, driving the core through its own JNI surface. The **Port smoke
   test** workflow installs that APK on an Android 10 emulator and fails unless our screen comes
   up with the core loaded. See [core/README.md](core/README.md).
2. **The shell app — 0.2-core.** The **Build APK** workflow builds the small 3DS PORT app: input
   layer plus the **first stage of the core, the loader**, which parses NCSD, NCCH and ExeFS
   headers out of your cartridge image and reports the title it found. It has no CPU, so it does
   not boot anything yet. See [ROADMAP.md](ROADMAP.md) and
   [docs/TECHNICAL-REALITY.md](docs/TECHNICAL-REALITY.md).

## Get the APK

**The real app (3DS PORT screen on the forked core):** Actions → **Native core (Azahar fork)** →
**Run workflow** → Artifacts → `3ds-port-native-apk`. About 40 minutes; it is a full C++ build.
Run the **Port smoke test** workflow afterwards to have CI install it on an emulator and prove
the screen comes up.

**The 3DS PORT shell app:** Actions → the latest **Build APK** run → **Artifacts** → `3ds-port-apk`.
The run page also carries a summary: version, package name, size, SHA-256, and exactly what the
core does and does not do in that build. Every push builds and self-tests automatically; you can
also start a run by hand with **Run workflow**.

The emulator smoke-test job (manual runs only) installs the APK on an Android 10 emulator,
launches it, and uploads a screenshot as the `launch-screenshot` artifact.

## The three claims

| Claim | Verdict |
| --- | --- |
| A 3DS emulator can run natively on Android 10 | **Yes.** It already exists in open source. |
| Full ahead-of-time translation is the way | **No.** 3DS games load, relocate and patch their own code while running. A warmed-up block cache gets most of the benefit. |
| "100X performance" | **No.** 100x is the gap between a bare interpreter and a JIT, and current emulators already use JITs. The remaining win is a few percent plus smoother frame pacing. |

## Why a fork

Emulating a 3DS needs ARM9/ARM11 cores, a PICA200 GPU decoder and shaders, the DSP, NCSD/NCCH/CIA
handling, and HLE for the 3DS OS services games call. That is a million-plus lines and roughly a
decade of team work (Citra 2013 → Lime3DS → Azahar). So the core is forked, not rewritten:
[`core/README.md`](core/README.md) explains the pin, the native build and the GPL obligations.
The Java shell keeps growing its own skeleton (the loader today) so the boundary between our code
and upstream code stays visible.

## Build

Needs JDK 17 and Android build-tools 34 + platform android-34. No Gradle, no AndroidX.

```bash
bash tools/test-core.sh   # loader self-test on the JVM, no Android needed
bash build.sh             # writes build/3ds-port-0.2-core.apk
```

Set `ANDROID_SDK_ROOT` and `JAVA_HOME` if your SDK is not at `~/tools/android-sdk` / `~/tools/jdk`.
The build runs aapt2, javac, d8, zipalign and apksigner, then verifies the signature and prints
the APK's badging.

## The core, stage by stage

`app/java/com/junepo9/ports3ds/core/` is plain Java with no Android imports, so the same code
runs in CI on a desktop JVM:

| Stage | File | State |
| --- | --- | --- |
| NCSD → NCCH → ExeFS loader | `CartImage.java` | done, self-tested |
| Core capability report shown in-app | `CoreStatus.java` | done |
| ARM11 CPU (2 × MPCore) interpreter | — | next milestone |
| ARM9 CPU, memory map/MMU, PICA200 GPU, DSP | — | not started |

`CartImage` reads headers by seeking, never loads the image into memory, and stops at an
encrypted partition instead of guessing — it does not ask for or ship decryption keys.

`tools/test-core.sh` builds a synthetic cartridge image (NCSD header, partition table, NCCH
header, exheader, ExeFS with `.code` and `banner`, RomFS region) and asserts every field the
loader extracts, plus the bare-NCCH and not-a-3DS cases. CI runs it before every APK build.

## What the app does today

- Opens a system file picker (SAF) and keeps read access to the chosen file.
- Runs the loader on it and shows the parsed structure: container, media ID, partitions,
  product code, title ID, exheader/ExeFS/RomFS sizes, ExeFS sections (`.code`, `banner`, …),
  compression and crypto state.
- Says plainly what blocks a boot on that file.
- Shows a black viewport with live multi-touch controls: D-pad, A/B/X/Y, L/R, Select/Start, with
  haptic feedback and the last input drawn on screen.
- Prints a device report (SoC, ABI, cores, RAM, GLES version, Vulkan) for the M1 device matrix.

## What it does not do

Execute 3DS code, render a frame, or boot a game. The loader is stage one; the CPU interpreter is
stage two.

## Legal

Upstream is **GPL-3.0-or-later**; any fork stays GPL-3.0-or-later. No ROMs, keys, firmware or
circumvention tooling. Dump your own cartridges.
