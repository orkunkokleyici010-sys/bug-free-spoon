package com.goalanthem

import org.junit.Assert.assertEquals
import org.junit.Test

class GoalDetectorTest {
    @Test
    fun leftSideBjkGoalIsOurGoal() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.LEFT)
        assertEquals(GoalResult.UNKNOWN, detector.update(MatchScore(0, 0)))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(1, 0)))
    }

    @Test
    fun rightSideBjkGoalIsOurGoal() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.RIGHT)
        assertEquals(GoalResult.UNKNOWN, detector.update(MatchScore(0, 0)))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(0, 1)))
    }

    @Test
    fun opponentGoalDoesNotCountAsOurGoal() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.LEFT)
        detector.update(MatchScore(0, 0))
        assertEquals(GoalResult.OPPONENT_GOAL, detector.update(MatchScore(0, 1)))
    }

    @Test
    fun unchangedScoreDoesNotTrigger() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.LEFT)
        detector.update(MatchScore(2, 1))
        assertEquals(GoalResult.NO_GOAL, detector.update(MatchScore(2, 1)))
    }

    @Test
    fun multipleGoalsInTheSameMatchCanTriggerRepeatedly() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.LEFT)
        assertEquals(GoalResult.UNKNOWN, detector.update(MatchScore(0, 0)))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(1, 0)))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(2, 0)))
        assertEquals(GoalResult.OPPONENT_GOAL, detector.update(MatchScore(2, 1)))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(3, 1)))
    }

    @Test
    fun decreasingOcrScoreDoesNotPoisonTrustedBaseline() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.LEFT)
        assertEquals(GoalResult.UNKNOWN, detector.update(MatchScore(1, 0)))
        assertEquals(GoalResult.UNKNOWN, detector.update(MatchScore(0, 0)))
        assertEquals(GoalResult.NO_GOAL, detector.update(MatchScore(1, 0)))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(2, 0)))
    }

    @Test
    fun repeatedScoreDoesNotRetriggerAfterGoal() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.RIGHT)
        detector.update(MatchScore(0, 0))
        assertEquals(GoalResult.OUR_GOAL, detector.update(MatchScore(0, 1)))
        assertEquals(GoalResult.NO_GOAL, detector.update(MatchScore(0, 1)))
    }

    @Test
    fun simultaneousScoreChangesAreUnknown() {
        val detector = GoalDetector()
        detector.setOurTeam(TeamSide.LEFT)
        detector.update(MatchScore(0, 0))
        assertEquals(GoalResult.UNKNOWN, detector.update(MatchScore(1, 1)))
    }
}
