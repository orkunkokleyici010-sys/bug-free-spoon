package com.goalanthem

import java.util.ArrayDeque

/** Resolves BJK's scoreboard side from a rolling OCR majority, then locks it. */
class TeamSideConsensus(
    private val maxSamples: Int = 5,
    private val windowMillis: Long = 4_000L,
    private val minimumVotes: Int = 3
) {
    private val observations = ArrayDeque<Pair<Long, TeamSide>>()
    var lockedSide: TeamSide? = null
        private set

    @Synchronized
    fun observe(side: TeamSide?, nowMillis: Long): TeamSide? {
        prune(nowMillis)
        if (lockedSide != null) return lockedSide
        if (side != null) {
            observations.addLast(nowMillis to side)
            while (observations.size > maxSamples) observations.removeFirst()
        }
        val left = observations.count { it.second == TeamSide.LEFT }
        val right = observations.count { it.second == TeamSide.RIGHT }
        val winner = if (left > right) TeamSide.LEFT else TeamSide.RIGHT
        val votes = maxOf(left, right)
        val margin = kotlin.math.abs(left - right)
        if (votes >= minimumVotes && margin >= 1) lockedSide = winner
        return lockedSide
    }

    @Synchronized
    fun summary(nowMillis: Long): String {
        prune(nowMillis)
        val left = observations.count { it.second == TeamSide.LEFT }
        val right = observations.count { it.second == TeamSide.RIGHT }
        return lockedSide?.let { "$it kilitli" } ?: "sol $left / sağ $right oy"
    }

    @Synchronized
    fun reset() {
        observations.clear()
        lockedSide = null
    }

    private fun prune(nowMillis: Long) {
        while (observations.isNotEmpty() &&
            nowMillis - observations.peekFirst().first > windowMillis
        ) observations.removeFirst()
    }
}
