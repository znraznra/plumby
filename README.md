<div align="center">

# Plumby!

**A minimalist, 100% offline canal-and-pipe routing puzzle game for Android.**

[![Platform](https://img.shields.io/badge/Platform-Android%20(API%2024%2B)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/znraznra/plumby)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://github.com/znraznra/plumby)
[![RAM Budget](https://img.shields.io/badge/RAM%20Footprint-%3C%20512MB%20Devices-0EA5E9?style=flat-square)](#low-memory-architecture)
[![Offline](https://img.shields.io/badge/Network-100%25%20Offline-22C55E?style=flat-square)](#privacy--zero-permissions)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square)](LICENSE)

</div>

---

## Official Download Notice

> **Important:** **GitHub Releases** (`https://github.com/znraznra/plumby/releases`) is the **sole official download source** for **Plumby!**.
> There is **no other official place** (no third-party APK mirrors, app stores, or external sites) authorized to distribute **Plumby!**. Always verify releases come directly from `znraznra/plumby`.

---

## About

**Plumby!** is a tactile, distraction-free hydraulic pipe-and-canal routing puzzle built by **znraznra**. Rotate modular straight, elbow, T-junction, cross, and pressure-gate tiles—and slide corner-bracketed track blocks—to route water from the brass Intake Main Valve to every Destination Cistern with zero open leaks.

Engineered from the ground up with a zero-allocation 4-bit port-bitmask Breadth-First Search (BFS) flow solver, vsync-synchronized Canvas water trailing, and lightweight `SoundPool` audio, **Plumby!** loads instantaneously and runs smoothly even on **512 MB RAM** Android devices—with **zero ads, zero analytics, zero accounts, and 100% offline play**.

---

## Features

- **Deterministic Solver-Verified Stages:** All **100 campaign levels** (plus unlimited seeded **Random Basins**) are generated deterministically via randomized DFS/Prim path-carving and verified by a primitive BFS `FlowSolver` for 100% leak-free solvability and exact **par move counts**.
- **Four Progressive Tiers:**
  - **Apprentice (Levels 1–15):** `5×5` basins with rotation-only pipes and single cisterns (6–10 par moves).
  - **Journeyman (Levels 16–40):** `6×6` basins introducing slidable corner-track tiles and locked brass couplings (10–16 par moves).
  - **Master Plumber (Levels 41–75):** `7×7` basins with dual cisterns, inline pressure gates, and tighter layouts (16–24 par moves).
  - **Grand Hydraulic (Levels 76–100):** `8×8` high-density basins with multi-cistern routes and stone obstacle blocks (22–32 par moves).
- **Dual Play Modes:**
  - **Live-Flow Canal Mode:** A brief valve-opening grace countdown gives you time to prepare before water advances continuously along connected pipes (with an optional **Fast-Flow Surge** hold button). Any water reaching an open port immediately triggers an overflow spill and halts flow.
  - **Blueprint Puzzle Mode:** Untimed strategic routing to seal every cistern and inline pressure gate in minimum moves.
- **Tactical Controls & HUD:**
  - **Move Counter vs. Par:** Tracks real-time moves alongside the stage par target for up to 3 stars.
  - **Undo & Reset Basin:** Full zero-allocation move-history `Undo` stack and instant stage reset.
  - **Optimal Hint with Recharge Timer:** Recommends the next optimal rotation or slide—highlighting the tile, ghost target orientation, clockwise arrow, and remaining tap count—governed by a 15-second recharge timer.
- **Smooth Animations & Fluid Synchronizer:**
  - Vsync-locked continuous fluid trailing across pipe bores and `PathMeasure` tracer streams from source to cisterns.
  - Smooth spring-eased 90° tile rotations, drag-and-slide transitions, and valve-shut level completion transitions.
- **Audio & Tactile Haptics (`FeedbackController`):**
  - Low-memory `SoundPool` engine playing crisp metallic clicks on pipe rotations, slide thuds, running water cues when flow begins, and completion/spill sounds (~40 KB total raw WAV assets).
  - Native `HapticFeedbackConstants` across tile taps, drag pickups, slide lock-ins, blocked tiles, and stage results (with `VibrationEffect` fallback).
- **Themes & Adaptive Layout:**
  - Switch between **System**, **Blueprint** (light), and **Slate Dark** themes, with optional **Unlock All Campaign Tiers** sandbox toggle in **Settings**.
  - Responsive `BoxWithConstraints` and Edge-to-Edge layout adapting cleanly between phones, foldables, and landscape/tablet screens.

---

## How to Play

1. **Rotate & Slide Pipe Tiles:** Tap any unlocked pipe tile to rotate it **90° clockwise**; drag corner-bracketed track tiles into adjacent empty basin sockets.
2. **Route Around Anchors:** Work around fixed stone obstacle blocks and heavy riveted **Locked Brass Couplings**, and route through inline **Pressure Gates** to unlock cisterns.
3. **Seal Every Cistern:** Connect the Intake Main Valve to all Destination Cisterns with **zero open pipe ends** (`LEAKS 0`) before water spills into the basin to earn up to 3 stars.

---

## Privacy & Zero Permissions

- **Zero invasive permissions:** No internet, storage, location, camera, microphone, or account permissions are requested or used (only standard install-time `VIBRATE` alongside `HapticFeedbackConstants` for tactile feedback).
- **100% local persistence:** Highest unlocked stage, per-stage star records, player preferences, and active mid-game resume snapshots are stored strictly on-device via Jetpack **DataStore** Preferences.
- **Android OS Auto Backup:** Configured with `android:allowBackup="true"`, `backup_rules.xml`, and `data_extraction_rules.xml` for seamless device transfers without accounts or servers.

---

## Low-Memory Architecture

| Component | Implementation | Memory Strategy |
| :--- | :--- | :--- |
| **Flow Solver & Grid** | 4-bit `PipeBits` masks, `ByteArray(64)`, and `IntArray(64)` BFS queue | Zero boxed grid objects, < 1 KB per stage state |
| **Fluid & Tile Renderer** | Compose `Canvas` with pre-allocated `FloatArray(64)` & reusable `PathMeasure` | Zero per-frame heap allocations at 60/120 fps |
| **Audio & Haptics** | `SoundPool` + pre-synthesized 22 kHz mono PCM WAVs + `HapticFeedbackConstants` | ~40 KB total decoded sample footprint |
| **Persistence** | Jetpack `DataStore` Preferences with packed binary-hex board serialization | Lightweight async disk I/O with zero SQL overhead |

---

## Build from Source

### Prerequisites
- JDK 17+
- Android SDK (`compileSdk 36`, `minSdk 24`)

### Commands

```bash
# Clone the official repository
git clone https://github.com/znraznra/plumby.git
cd plumby

# Run JVM engine & ViewModel unit tests
./gradlew :app:testDebugUnitTest --tests "com.example.PlumbyEngineTest"

# Build debug APK
./gradlew :app:assembleDebug
```

On Windows:

```bat
gradlew.bat :app:testDebugUnitTest --tests "com.example.PlumbyEngineTest"
gradlew.bat :app:assembleDebug
```

---

## License

Licensed under the [MIT License](LICENSE) © 2026 **znraznra**.
