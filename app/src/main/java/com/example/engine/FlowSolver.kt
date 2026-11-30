package com.example.engine

/**
 * Reusable zero-allocation BFS hydro-flow solver backed by fixed primitive arrays.
 * Evaluates connected wet segments, open leaks, pressurized inline gates, and sealed win state.
 */
class FlowSolver {
    companion object {
        private const val MAX_CELLS = 64 // 8x8 max grid
    }

    private val queue = IntArray(MAX_CELLS)
    val depth = IntArray(MAX_CELLS)
    val leakMask = IntArray(MAX_CELLS)

    data class FlowSummary(
        val wetCount: Int,
        val totalCisterns: Int,
        val wetCisterns: Int,
        val totalGates: Int,
        val pressurizedGates: Int,
        val gatesUnlocked: Boolean,
        val leakCount: Int,
        val frontierWarningCount: Int,
        val spillCellIndex: Int,
        val maxWetDepth: Int,
        val isWon: Boolean
    )

    fun evaluate(
        gridSize: Int,
        types: ByteArray,
        masks: ByteArray,
        maxFlowRadius: Int = Int.MAX_VALUE
    ): FlowSummary {
        val total = gridSize * gridSize
        for (i in 0 until total) {
            depth[i] = -1
            leakMask[i] = 0
        }

        var head = 0
        var tail = 0
        var totalCisterns = 0
        var totalGates = 0

        for (i in 0 until total) {
            when (types[i]) {
                PipeBits.TYPE_SOURCE -> {
                    depth[i] = 0
                    queue[tail++] = i
                }
                PipeBits.TYPE_CISTERN -> totalCisterns++
                PipeBits.TYPE_PRESSURE_GATE -> totalGates++
            }
        }

        var maxDepthSeen = 0
        while (head < tail) {
            val idx = queue[head++]
            val d = depth[idx]
            if (d > maxDepthSeen) maxDepthSeen = d
            if (d >= maxFlowRadius) continue

            val r = idx / gridSize
            val c = idx % gridSize
            val m = masks[idx].toInt() and 0xF

            // North
            if ((m and PipeBits.NORTH) != 0 && r > 0) {
                val nIdx = idx - gridSize
                if (depth[nIdx] == -1 && (masks[nIdx].toInt() and PipeBits.SOUTH) != 0 && isConductive(types[nIdx])) {
                    depth[nIdx] = d + 1
                    queue[tail++] = nIdx
                }
            }
            // East
            if ((m and PipeBits.EAST) != 0 && c < gridSize - 1) {
                val nIdx = idx + 1
                if (depth[nIdx] == -1 && (masks[nIdx].toInt() and PipeBits.WEST) != 0 && isConductive(types[nIdx])) {
                    depth[nIdx] = d + 1
                    queue[tail++] = nIdx
                }
            }
            // South
            if ((m and PipeBits.SOUTH) != 0 && r < gridSize - 1) {
                val nIdx = idx + gridSize
                if (depth[nIdx] == -1 && (masks[nIdx].toInt() and PipeBits.NORTH) != 0 && isConductive(types[nIdx])) {
                    depth[nIdx] = d + 1
                    queue[tail++] = nIdx
                }
            }
            // West
            if ((m and PipeBits.WEST) != 0 && c > 0) {
                val nIdx = idx - 1
                if (depth[nIdx] == -1 && (masks[nIdx].toInt() and PipeBits.EAST) != 0 && isConductive(types[nIdx])) {
                    depth[nIdx] = d + 1
                    queue[tail++] = nIdx
                }
            }
        }

        var wetCount = 0
        var wetCisterns = 0
        var pressurizedGates = 0
        var leakCount = 0
        var frontierWarningCount = 0
        var spillCellIndex = -1

        for (i in 0 until total) {
            val d = depth[i]
            if (d < 0) continue
            wetCount++

            when (types[i]) {
                PipeBits.TYPE_CISTERN -> wetCisterns++
                PipeBits.TYPE_PRESSURE_GATE -> pressurizedGates++
            }

            val r = i / gridSize
            val c = i % gridSize
            val m = masks[i].toInt() and 0xF
            var leaks = 0

            if ((m and PipeBits.NORTH) != 0) {
                if (r == 0 || !isMated(types[i - gridSize], masks[i - gridSize], PipeBits.SOUTH)) {
                    leaks = leaks or PipeBits.NORTH
                }
            }
            if ((m and PipeBits.EAST) != 0) {
                if (c == gridSize - 1 || !isMated(types[i + 1], masks[i + 1], PipeBits.WEST)) {
                    leaks = leaks or PipeBits.EAST
                }
            }
            if ((m and PipeBits.SOUTH) != 0) {
                if (r == gridSize - 1 || !isMated(types[i + gridSize], masks[i + gridSize], PipeBits.NORTH)) {
                    leaks = leaks or PipeBits.SOUTH
                }
            }
            if ((m and PipeBits.WEST) != 0) {
                if (c == 0 || !isMated(types[i - 1], masks[i - 1], PipeBits.EAST)) {
                    leaks = leaks or PipeBits.WEST
                }
            }

            leakMask[i] = leaks
            if (leaks != 0) {
                leakCount++
                if (maxFlowRadius < Int.MAX_VALUE) {
                    if (d < maxFlowRadius) {
                        if (spillCellIndex == -1) spillCellIndex = i
                    } else if (d == maxFlowRadius) {
                        frontierWarningCount++
                    }
                }
            }
        }

        val gatesUnlocked = pressurizedGates == totalGates
        val allCisternsWet = totalCisterns > 0 && wetCisterns == totalCisterns
        val isWon = allCisternsWet && gatesUnlocked && leakCount == 0

        return FlowSummary(
            wetCount = wetCount,
            totalCisterns = totalCisterns,
            wetCisterns = wetCisterns,
            totalGates = totalGates,
            pressurizedGates = pressurizedGates,
            gatesUnlocked = gatesUnlocked,
            leakCount = leakCount,
            frontierWarningCount = frontierWarningCount,
            spillCellIndex = spillCellIndex,
            maxWetDepth = maxDepthSeen,
            isWon = isWon
        )
    }

    private fun isConductive(type: Byte): Boolean {
        return type != PipeBits.TYPE_EMPTY && type != PipeBits.TYPE_OBSTACLE
    }

    private fun isMated(neighborType: Byte, neighborMask: Byte, expectedPort: Int): Boolean {
        return isConductive(neighborType) && (neighborMask.toInt() and expectedPort) != 0
    }
}
