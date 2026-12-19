package com.goalanthem

/** Left/right refer to the scoreboard positions, not home/away. */
enum class TeamSide {
    LEFT,
    RIGHT
}

data class MatchScore(
    val leftGoals: Int,
    val rightGoals: Int
)

enum class GoalResult {
    OUR_GOAL,
    OPPONENT_GOAL,
    NO_GOAL,
    UNKNOWN
}

/**
 * Compares consecutive scoreboard readings. A side must be selected before
 * score changes can be assigned to the user's team.
 */
class GoalDetector {
    private var ourSide: TeamSide? = null
    private var previousScore: MatchScore? = null

    fun setOurTeam(side: TeamSide) {
        if (ourSide != side) {
            ourSide = side
            previousScore = null
        }
    }

    fun update(score: MatchScore): GoalResult {
        val side = ourSide ?: run {
            previousScore = score
            return GoalResult.UNKNOWN
        }

        val previous = previousScore
        if (previous == null) {
            previousScore = score
            return GoalResult.UNKNOWN
        }

        // A decrease is treated as a bad OCR frame. Keep the last trusted
        // baseline so a later correct read cannot look like a new goal.
        if (score.leftGoals < previous.leftGoals ||
            score.rightGoals < previous.rightGoals
        ) {
            return GoalResult.UNKNOWN
        }

        previousScore = score

        val leftChanged = score.leftGoals > previous.leftGoals
        val rightChanged = score.rightGoals > previous.rightGoals

        if (leftChanged && rightChanged) return GoalResult.UNKNOWN
        if (!leftChanged && !rightChanged) return GoalResult.NO_GOAL

        val scoringSide = if (leftChanged) TeamSide.LEFT else TeamSide.RIGHT
        return if (scoringSide == side) {
            GoalResult.OUR_GOAL
        } else {
            GoalResult.OPPONENT_GOAL
        }
    }

    fun reset() {
        previousScore = null
        ourSide = null
    }
}
