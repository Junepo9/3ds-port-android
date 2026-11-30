# 3DS on Android — native port project (Android 10+)

Running a real Nintendo 3DS emulator core **natively on Android 10 and newer**, built as a
fork of an emulator that already works — not written from zero.

**Status: foundation.** This repo currently contains the plan and the engineering grounds,
not a compiled emulator. See [ROADMAP.md](ROADMAP.md) for what ships and when, and
[docs/TECHNICAL-REALITY.md](docs/TECHNICAL-REALITY.md) before believing any performance number,
including mine.

---

## The three claims, answered up front

| Claim | Verdict |
| --- | --- |
| A 3DS emulator can run natively on Android 10 | **Yes.** It already exists in open source and people play on it today. |
| "Translate ahead of time" (full AOT) is the way to get there | **No.** 3DS games load, relocate and patch their own code at runtime; you cannot translate the whole thing before you run it. A cached, warmed-up JIT gets you most of the benefit. |
| "100X performance" | **No.** 100x is the real gap between a naive interpreter and a JIT — and current emulators already use JITs. The gain left on the table is a few percent plus smoother frame pacing. |

None of that makes the project pointless. It makes it a *port*, and ports are how this gets
onto phones properly.

---

## Why this is a fork and not a rewrite

To emulate a 3DS from scratch you need, at minimum:

- ARM9 and ARM11 CPU cores (with Thumb, DSP, and the cache/maintenance quirks games rely on)
- A PICA200 GPU command decoder, rasterizer and shader interpreter
- The DSP audio core and its HLE
- NCSD / NCCH / CIA container parsing and encryption handling
- High-level emulation of the 3DS OS services games call into (fs, srv, hid, gsp, ndm…)
- Input, motion, camera, save states, netplay

That is on the order of a million-plus lines and roughly a decade of full-time team work
(Citra began in 2013; its lineage continued through Lime3DS into **Azahar**). One person in a
chat window does not rewrite that, and claiming otherwise would be the actual con.

So the project is: **take a proven GPL-3.0 emulator core, make it first-class on Android 10-era
devices, and measure the result honestly.**

---

## Why Android 10 specifically

`minSdkVersion 29`, targeted deliberately:

- **64-bit only.** No 32-bit JNI path to maintain; the JIT and renderer get one ABI.
- **Scoped storage + SAF.** ROM picking goes through the system file picker, no broad
  storage permission, no `WRITE_EXTERNAL_STORAGE` theatre.
- **Vulkan 1.1 is a sane floor** on most Android 10 hardware, so the renderer has one
  modern path instead of three legacy ones.
- **Thermal and performance APIs** are actually usable for frame pacing decisions.

The trade-off is honest too: Android 10 devices are old now. Getting modern code to run on them
is a tuning problem more than a feature problem, and some of that hardware will simply not reach
playable speed on demanding games no matter what the code does.

---

## What this project will contain

1. A fork of the upstream core, buildable with the Android NDK and Gradle.
2. A device matrix with **measured** numbers (frame time, not vibes).
3. Persistent block cache + shader cache: the defensible version of "translate ahead of time".
4. Android 10-specific tuning: SAF ROM browser, controller mapping, per-game profiles,
thermal-aware pacing.

Milestones and their pass/fail criteria: [ROADMAP.md](ROADMAP.md).

---

## Building (once the fork lands in M0)

Requirements: Android Studio, NDK r26+, CMake, a 64-bit ARM Android 10+ device.
Upstream Azahar's Android build documentation is the source of truth for toolchain versions;
this repo will pin exact commands and versions at M0 rather than guessing them now.

```
# placeholder — real commands are added when the fork is committed (M0)
git clone --recursive https://github.com/Junepo9/3ds-port-android.git
cd 3ds-port-android
./gradlew assembleDebug
```

---

## Legal and ethical boundaries

- The upstream core is **GPL-3.0-or-later**. Any fork stays GPL-3.0-or-later, source and
  notices included. No relicensing, no closed builds.
- **No game ROMs, no CIA files, no AES keys, no firmware** will ever be committed here.
  Dump your own cartridges. This is a technical project, not a game library.
- No circumvention tooling. If a feature needs the user's own legally-dumped data, it asks for it.

---

## Honest status

I can build this repo, write the plan, and set the milestones. I cannot *prove* a working
emulator in a chat message, and I will not pretend to. The proof is an APK measured on a real
phone — that is milestone M0 through M2, and it produces numbers whether they flatter the
project or not.
