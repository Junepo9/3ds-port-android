# Roadmap

Each milestone has a **pass condition** — something observable, not a feeling. If a milestone
fails its condition, that gets written down too.

## Where this stands right now

- **The fork is done.** [Junepo9/azahar](https://github.com/Junepo9/azahar) is a GPL-3.0-or-later
  fork of Azahar, pinned at `3625aa00` in [`core/AZAHAR_PIN`](core/AZAHAR_PIN). The **Native core
  (Azahar fork)** workflow compiles it to a signed ARM64 APK and publishes the artifact with the
  source commit and SHA-256. `tools/vendor-azahar.sh` checks the same commit out locally.
- `tools/test-core.sh` and the `Build APK` workflow exist: every push self-tests the loader,
  builds a signed APK, writes a run summary and uploads the APK as an artifact.
- The loader stage is real code in `app/java/com/junepo9/ports3ds/core/`: NCSD partition table,
  NCCH header, exheader flag, ExeFS section list. It is self-tested against a synthetic image,
  so a parsing bug fails CI before an APK is produced.
- The 3DS PORT app is still a separate Java front end. Merging it with the forked core's JNI
  surface is the next milestone — until then the native APK uses Azahar's own UI.

---

## M0 — Fork and build (target: 2–4 weeks)

- **Done:** fork the upstream Azahar core, unmodified first —
  [Junepo9/azahar](https://github.com/Junepo9/azahar), pinned at `3625aa00` in
  [`core/AZAHAR_PIN`](core/AZAHAR_PIN), built by the **Native core (Azahar fork)** workflow.
- `minSdkVersion 29`, 64-bit ARM — inherited unchanged from upstream.
- Pin the toolchain: JDK 17, NDK `27.3.13750724`, CMake `3.30.3`, Gradle wrapper 8.14.5 — written
  into the workflow and `core/README.md`.
- Keep GPL-3.0-or-later notices intact; publish every change to the fork.
- Build on an Android 10 physical device.

**Pass condition:** the app launches on a real Android 10 device, boots a self-dumped title past
the title screen, and does not crash on a 10-minute run.
**Pass condition:** `./gradlew assembleDebug` succeeds from a clean clone on a machine that is not mine.

**Progress:**

- The fork exists and stays GPL-3.0-or-later: source is public, `LICENSE.txt` untouched, every
  change published there.
- `tools/vendor-azahar.sh` checks out that exact commit; CI builds the same commit with NDK
  `27.3.13750724`, CMake `3.30.3` and JDK 17, and uploads a signed ARM64 APK with its SHA-256.
- The Java shell is still a separate front end. Merging the two — the 3DS PORT UI running the
  forked core's JNI surface instead of Azahar's ready-made front end — is the open part of M0.
- CI builds and self-tests the shell APK on every push, and a manual run installs and launches it
  on an Android 10 emulator.

### M0.5 — Core skeleton before the fork (in progress)

The loader is written here rather than copied, so the boundary between "our code" and "upstream
code" is clear now that the fork has landed:

| Stage | State |
| --- | --- |
| NCSD → NCCH → ExeFS parsing, `.code` location | done, self-tested in CI |
| Boot-blocker report (encrypted, no `.code`, wrong container) | done |
| 3DS PORT UI driving the forked core (JNI bridge) | next |
| ARM11 interpreter (2 cores, 268 MHz, Thumb-2) | optional — the fork's dynarmic handles this |
| ARM9 interpreter | optional — the fork has one |
| Memory map, MMU, FCRAM/VRAM | inherited from the fork |
| PICA200 command stream, shaders | inherited from the fork |
| DSP audio | inherited from the fork |

**Pass condition for the JNI bridge:** the 3DS PORT app starts the forked core, loads a
self-dumped title through it and shows the core's own frame output instead of the loader dialog.

---

## M1 — Baseline measurement (target: 1–2 weeks)

Before any tuning, find out where we actually stand.

- Pick 5 test titles spanning light (2D/VN), moderate, and heavy (open-world 3D).
- Capture per title: average FPS, p95 frame time, first-second hitch count, and FPS at
  minute 20 (thermal steady state).
- Publish the device matrix: SoC, RAM, Android version, driver, result.

**Pass condition:** a published table of numbers a sceptic can reproduce on the same hardware.

This is the anti-hand-waving milestone. Everything after it is judged against this table.

---

## M2 — "Ahead of time", done properly (target: 4–8 weeks)

Full static AOT translation is not possible here (see
docs/TECHNICAL-REALITY.md). The achievable version of the idea:

- **Persist the JIT block cache** to disk keyed by title ID + core version, and load it on
  next launch, so the second run starts warm instead of re-translating.
- **Persist compiled shaders** (Vulkan pipeline cache) alongside it.
- **Cache texture decode / format conversion** results.
- **Invalidate correctly.** Any self-modifying or loaded code must still hand control back
  to the recompiler. Correctness first; a cache that runs fast and wrong is worthless.

**Pass condition:** second-launch cold-start hitch count drops measurably vs M1 on the same
titles, with zero new accuracy failures in the core's own test suite.

**Realistic expectation:** smoother starts and fewer stutters. Low single-digit to low-double-digit
percent on average FPS at best. Anyone promising more is selling something.

---

## M3 — Renderer path for Android 10 GPUs (target: 4–8 weeks)

- Vulkan: fewer pipeline stalls, better descriptor reuse, async texture upload.
- Resolution scaling that costs what it says it costs.
- Investigate the mid-range Mali/Adreno drivers common on Android 10 hardware.

**Pass condition:** no regression in accuracy, and p95 frame time improves on at least one
test title without touching average FPS claims dishonestly.

---

## M4 — Scheduling and thermals (target: 2–4 weeks)

- Thread affinity that keeps the emulation thread off little cores.
- Big.LITTLE-aware worker placement for the renderer and the DSP.
- Thermal-aware frame pacing: prefer a locked, slightly lower speed over a sawtooth.

**Pass condition:** minute-20 FPS is within 15% of minute-1 FPS on the moderate test title.
Throttling resistance is the most underrated win on phones.

---

## M5 — Playability (target: ongoing)

- SAF-based ROM browser, no broad storage permissions.
- Controller mapping and touch layouts.
- Per-game profiles that persist settings and cache together.
- Save states with an on-disk format that survives core updates.

**Pass condition:** you can pick a ROM, configure a controller, play for an hour, come back and
resume, without touching a config file.

---

## Explicitly out of scope

- Rewriting the emulator core from scratch.
- Full static ahead-of-time translation of 3DS binaries.
- Any "100X" performance target. It does not correspond to a real baseline.
- Bundling ROMs, keys or firmware.
- Closed-source or non-GPL distribution.
