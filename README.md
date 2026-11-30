# Plumby!

A tactile, 100% offline canal-and-pipe routing puzzle game for Android built with Kotlin, Jetpack Compose, and Material 3 — engineered with a strict low-memory footprint to run smoothly even on 512MB RAM devices.

---

## Overview

In **Plumby!**, you route water from an **Intake Main Valve** through modular straight, elbow, T-junction, cross, and pressure-gate pipes into **Destination Cisterns** with zero open leaks.

Play across **100 deterministic campaign stages** (plus unlimited seeded **Random Basins**) in two distinct modes:

- **Live-Flow Canal Mode:** Water advances smoothly segment-by-segment once the main valve opens (with an optional **Fast-Flow Surge** hold button). Rotate and slide pipes ahead of the advancing wavefront before any open port spills into the basin.
- **Blueprint Puzzle Mode:** Untimed strategic routing where you connect all sources and inline pressure gates to every cistern with 100% sealed pipes in minimum moves.

---

## Features

- **Tactile Pipe & Basin Mechanics:**
  - **Rotatable Pipes:** Tap unlocked `Straight`, `90° Elbow`, `T-Junction`, `4-Way Cross`, and `Pressure Gate` tiles for smooth 90° clockwise rotation animations.
  - **Slidable Track Tiles:** Drag corner-bracketed pipes into adjacent empty basin sockets (introduced in Tier 2) with spring-assisted glide and snap-back physics.
  - **Locked Brass Couplings & Obstacles:** Fixed architectural waypoints and stone blocks that shape creative routing.
  - **Inline Pressure Gates:** Secondary shutoff valves that must be pressurized before downstream cisterns unlock.
- **Real-Time Fluid Simulation:**
  - Global vsync-synchronized wavefront animation (`Canvas` + `PathMeasure`) that trails smoothly through connected pipes, highlights sealed routes, and immediately freezes and halts on open-port spills.
- **Audio & Haptic Feedback:**
  - Lightweight `SoundPool` audio engine playing mechanical pipe clicks on rotation, slide thuds, running water rushes when flow starts, and completion/spill cues (~40KB total raw PCM assets).
  - Tactile `HapticFeedbackConstants` feedback across rotations, drag pickups, tile lock-ins, blocked taps, and stage outcomes (with `VibrationEffect` fallback).
- **Offline Progress & Polish:**
  - Persistent `DataStore` storage for highest unlocked stage, per-level stars/best moves, active mid-game session resume, and hint recharge timers.
  - Real-time **Move Counter** vs. par target, **Undo** stack, optimal **Hint** overlay with 15s recharge cooldown, adaptive light/dark Material 3 themes, and a valve-shut level transition overlay.

---

## Progression Tiers

| Tier | Title | Levels | Grid | Mechanics Introduced | Par Target |
| :--- | :--- | :---: | :---: | :--- | :---: |
| **Tier 1** | Apprentice | 1 – 15 | `5×5` | Rotation pipes, single cistern | 6 – 10 |
| **Tier 2** | Journeyman | 16 – 40 | `6×6` | Slidable track tiles & locked brass couplings | 10 – 16 |
| **Tier 3** | Master Plumber | 41 – 75 | `7×7` | Dual cisterns & inline pressure gates | 16 – 24 |
| **Tier 4** | Grand Hydraulic | 76 – 100 | `8×8` | Multi-cistern layouts & dense obstacle basins | 22 – 32 |

---

## Architecture & Low-Memory Design

Plumby! is built to avoid per-frame allocations and stay comfortably within 512MB RAM budgets:

- **Zero-Allocation Bitmask Engine (`engine/`):**
  - `PipeBits`: 4-bit N/E/S/W port bitmasks, compact `ByteArray` cell types/flags, and constant-time bitwise rotations.
  - `FlowSolver`: Pre-allocated fixed `IntArray(64)` BFS queue, wet depth map, and leak masks.
  - `LevelGenerator`: Seeded deterministic DFS/Prim path carver guaranteeing 100% leak-free, solvable levels and exact par move counts across all 100 stages.
- **Persistence (`data/`):**
  - `ProgressRepository`: Jetpack Preferences `DataStore` storing player settings, campaign records, and serialized active level snapshots.
- **Audio & Haptics (`audio/`):**
  - `FeedbackController`: Pre-loaded `SoundPool` + `HapticFeedbackConstants` controller.
- **UI (`ui/`):**
  - `MainActivity`: App routing, theme container, and `ValveShutTransitionOverlay`.
  - `HomeScreen`: Stage selector, tier overview, mode toggle, and seeded random basin launcher.
  - `GameScreen`, `PlumbyBoardCanvas`, `MoveCounter`, `GameViewModel`: Reactive `StateFlow` game loop and custom Compose `Canvas` renderer.
  - `SettingsScreen`: Audio, haptics, theme, default mode, progress reset, and developer info.

---

## Tech Stack

- **Language:** Kotlin (JVM 11)
- **UI:** Jetpack Compose + Material Design 3 (Adaptive `BoxWithConstraints` & Edge-to-Edge)
- **State & Persistence:** AndroidX Lifecycle `ViewModel`, Kotlin Coroutines/`StateFlow`, Jetpack `DataStore` Preferences
- **Audio & Haptics:** Android `SoundPool`, `HapticFeedbackConstants`, `VibrationEffect`
- **Testing:** JUnit 4, `kotlinx-coroutines-test`, Robolectric

---

## Building & Running Tests

- **Compile Debug APK:**
  ```bash
  gradle :app:assembleDebug
  ```
- **Run Engine & ViewModel Unit Tests:**
  ```bash
  gradle :app:testDebugUnitTest --tests "com.example.PlumbyEngineTest"
  ```

---

## Project Identity

- **App Name:** Plumby!
- **Project Slug:** `plumby`
- **Application ID:** `com.znraznra.plumby`
- **Developer:** `znraznra`
- **Min SDK / Target SDK:** `24` / `36`
