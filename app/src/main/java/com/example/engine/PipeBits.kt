package com.example.engine

/**
 * Compact 4-bit direction bitmasks and cell constants for zero-allocation board simulation.
 * Designed for minimal heap footprint on 512MB RAM devices.
 */
object PipeBits {
    const val NORTH = 1 shl 0 // 1
    const val EAST = 1 shl 1  // 2
    const val SOUTH = 1 shl 2 // 4
    const val WEST = 1 shl 3  // 8
    const val ALL_DIRS = NORTH or EAST or SOUTH or WEST

    // Cell Types (stored in ByteArray)
    const val TYPE_EMPTY: Byte = 0
    const val TYPE_OBSTACLE: Byte = 1
    const val TYPE_SOURCE: Byte = 2
    const val TYPE_CISTERN: Byte = 3
    const val TYPE_STRAIGHT: Byte = 4
    const val TYPE_ELBOW: Byte = 5
    const val TYPE_TEE: Byte = 6
    const val TYPE_CROSS: Byte = 7
    const val TYPE_PRESSURE_GATE: Byte = 8

    // Tile Behavior Flags (stored in ByteArray)
    const val FLAG_NONE: Byte = 0
    const val FLAG_LOCKED_BRASS: Byte = 1
    const val FLAG_SLIDABLE: Byte = 2
    const val FLAG_ROTATABLE: Byte = 4

    fun rotateCW(mask: Int): Int {
        val m = mask and 0xF
        return ((m shl 1) and 0xF) or ((m ushr 3) and 1)
    }

    fun rotateCCW(mask: Int): Int {
        val m = mask and 0xF
        return ((m ushr 1) and 0x7) or ((m and 1) shl 3)
    }

    fun opposite(dir: Int): Int {
        val d = dir and 0xF
        return ((d shl 2) and 0xF) or (d ushr 2)
    }

    fun rotationDistanceCW(fromMask: Int, toMask: Int): Int {
        var cur = fromMask and 0xF
        val target = toMask and 0xF
        for (steps in 0..3) {
            if (cur == target) return steps
            cur = rotateCW(cur)
        }
        return 0
    }

    fun inferPipeType(mask: Int): Byte {
        val m = mask and 0xF
        return when (Integer.bitCount(m)) {
            2 -> if (m == (NORTH or SOUTH) || m == (EAST or WEST)) TYPE_STRAIGHT else TYPE_ELBOW
            3 -> TYPE_TEE
            4 -> TYPE_CROSS
            else -> TYPE_STRAIGHT
        }
    }
}

enum class GameMode(val label: String, val shortLabel: String) {
    LIVE_FLOW("Live-Flow Canal", "LIVE-FLOW"),
    BLUEPRINT("Blueprint Puzzle", "BLUEPRINT")
}

enum class Tier(
    val number: Int,
    val title: String,
    val gridSize: Int,
    val levelRange: IntRange,
    val parMin: Int,
    val parMax: Int,
    val pulseIntervalMs: Long,
    val summary: String
) {
    APPRENTICE(
        number = 1,
        title = "Apprentice",
        gridSize = 5,
        levelRange = 1..15,
        parMin = 6,
        parMax = 10,
        pulseIntervalMs = 1450L,
        summary = "5×5 basins · Rotation pipes · Single cistern"
    ),
    JOURNEYMAN(
        number = 2,
        title = "Journeyman",
        gridSize = 6,
        levelRange = 16..40,
        parMin = 10,
        parMax = 16,
        pulseIntervalMs = 1300L,
        summary = "6×6 basins · Slidable tracks & brass couplings"
    ),
    MASTER_PLUMBER(
        number = 3,
        title = "Master Plumber",
        gridSize = 7,
        levelRange = 41..75,
        parMin = 16,
        parMax = 24,
        pulseIntervalMs = 1180L,
        summary = "7×7 basins · Dual cisterns & pressure gates"
    ),
    GRAND_HYDRAULIC(
        number = 4,
        title = "Grand Hydraulic",
        gridSize = 8,
        levelRange = 76..100,
        parMin = 22,
        parMax = 32,
        pulseIntervalMs = 1050L,
        summary = "8×8 basins · Multi-cistern & tight blocks"
    );

    companion object {
        const val TOTAL_CAMPAIGN_LEVELS = 100

        fun forLevel(levelNumber: Int): Tier {
            return when {
                levelNumber <= 15 -> APPRENTICE
                levelNumber <= 40 -> JOURNEYMAN
                levelNumber <= 75 -> MASTER_PLUMBER
                else -> GRAND_HYDRAULIC
            }
        }
    }
}
