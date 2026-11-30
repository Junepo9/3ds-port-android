# Technical reality: AOT translation and the 100X claim

This document exists so the project's claims can be checked rather than trusted. If I am wrong
about something here, the argument is in the open and can be corrected.

---

## 1. What "ahead of time" would have to mean on a 3DS

AOT translation means: take the program's machine code, translate it to the host's instruction
set *before* it runs, and execute the result. That works beautifully on platforms where code is
static and loaded predictably — like a console with a fixed cartridge image, or a compiled app.

The 3DS is not that platform:

- **Code is loaded at runtime.** Titles read executable segments off the cartridge into FCRAM
  during play, on demand, page by page.
- **Titles relocate and patch themselves.** Address fixups, overlays swapped in and out,
  jump tables rewritten in memory.
- **Some code is generated or decrypted at runtime.** Copy protection and anti-tamper paths
  build or transform instructions immediately before executing them.
- **Code and data share the same memory.** There is no clean read-only `.text` wall; the
  emulator cannot assume a page that holds instructions is not also being written to.
- **Two cores, not one.** ARM9 and ARM11 run different code with different behavior.

A translator that ran before the game started would have no idea what to translate. You cannot
statically enumerate the code pages of an arbitrary 3DS title without running it — which is the
exact thing AOT is supposed to avoid. So:

> **Full ahead-of-time translation of a 3DS title is not a performance technique. It is an
> unsolved static analysis problem.**

---

## 2. What emulators do instead, and why that is already "AOT-ish"

Modern 3DS emulation uses **block-level dynamic recompilation**: the emulator watches execution,
takes a basic block of guest instructions the first time it runs, translates it to native ARM64
once, keeps it in a cache, and jumps straight to the cached native block next time.

That is translation *just ahead of* execution rather than ahead of the program. Practically, it
is the same win as AOT for anything that runs more than once — which, in a game loop, is nearly
everything.

This is also where the number 100 comes from, and why it is true but misleading:

| Approach | Relative speed |
| --- | --- |
| Instruction-by-instruction interpreter | 1x |
| Cached block recompiler (what emulators ship today) | roughly 10x–100x faster |

So a 100x factor over a naive interpreter is real. But the region's emulators are **already on
the fast side of that table**. A new project cannot collect 100x again; it would have to beat
work that already spent that gain, on the same hardware, in the same language, with the same
ARM64 backend.

The honest version of the idea — and what this repo actually plans to build — is a **persistent
block cache**: keep the translations on disk, reload them next launch, and pre-warm shaders.
That gets you a warmer start and fewer hitches. It does not get you 100x.

---

## 3. Where the remaining performance actually is

Ranked by what typically shows up when profiling an Android emulator:

1. **Shader/pipeline compilation stalls.** Huge single-frame hitches. Cacheable. Real win.
2. **Texture decode and format conversion.** Repeated every time the same texture is loaded.
   Cacheable. Real win.
3. **Thread scheduling on big.LITTLE.** Emulation thread parked on a little core is a
   double-digit percent loss in some scenes.
4. **Thermal throttling.** The difference between minute 1 and minute 20 is frequently larger
   than any code optimisation in this document.
5. **Render resolution and bandwidth pressure** on mid-range Android 10 GPUs.
6. **JIT cache invalidation and lookup overhead.** Small, persistent, tunable.

Notice that almost nothing on that list is "make the CPU translator faster." The translator was
solved years ago by people who are still maintaining it.

---

## 4. Honest expectations by hardware

These are expectations, not measurements from this repo — M1 exists to replace them with real
numbers and I will publish whatever comes out:

- **Flagship SoC (Snapdragon 8-series, Dimensity 9000-series):** many titles playable to
  full speed; heavy titles still need resolution scaling.
- **Mid-range (Snapdragon 6/7-series, Helio G-series):** light 2D titles and simple 3D at
  reduced resolution; demanding games will not reach full speed regardless of tuning.
- **Android 10-era budget devices:** expect menus and 2D games; understand that the CPU cost
  of emulating two ARM cores plus a GPU is simply not in the device's budget.

No amount of caching changes the last line. That is the part people selling "100X on any phone"
will not tell you.

---

## 5. What I can and cannot prove

**I can:** write the plan, structure the fork, set measurable milestones, implement caching and
scheduling work, and report results including the disappointing ones.

**I cannot:** prove a working emulator, an AOT solution, or a 100x speedup by asserting it. Those
claims are only provable by a built APK and a stopwatch on a physical device. That is M0–M1, and
it takes weeks of build and measurement work on hardware — not a message.

If someone tells you otherwise, ask them for the frame-time graph first.
