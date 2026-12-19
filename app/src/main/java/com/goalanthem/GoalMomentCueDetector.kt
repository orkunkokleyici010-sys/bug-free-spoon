package com.goalanthem

/** Recognizes the eFootball post-goal menu regardless of its screen position. */
object GoalMomentCueDetector {
    fun isGoalCelebrationMenu(rawText: String): Boolean {
        val normalized = ScoreboardParser.normalize(rawText)
        return normalized.contains("GOLSEVINCI") ||
            normalized.contains("GOALCELEBRATION")
    }
}
