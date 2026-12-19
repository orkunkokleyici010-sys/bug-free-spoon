package com.goalanthem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TeamSideConsensusTest {
    @Test
    fun locksAfterThreeMatchingReads() {
        val c = TeamSideConsensus()
        assertNull(c.observe(TeamSide.LEFT, 0))
        assertNull(c.observe(TeamSide.LEFT, 400))
        assertEquals(TeamSide.LEFT, c.observe(TeamSide.LEFT, 800))
    }

    @Test
    fun toleratesOneContradictoryRead() {
        val c = TeamSideConsensus()
        c.observe(TeamSide.LEFT, 0)
        c.observe(TeamSide.RIGHT, 300)
        c.observe(TeamSide.LEFT, 600)
        assertEquals(TeamSide.LEFT, c.observe(TeamSide.LEFT, 900))
    }

    @Test
    fun doesNotFlipAfterLock() {
        val c = TeamSideConsensus()
        c.observe(TeamSide.RIGHT, 0)
        c.observe(TeamSide.RIGHT, 300)
        assertEquals(TeamSide.RIGHT, c.observe(TeamSide.RIGHT, 600))
        assertEquals(TeamSide.RIGHT, c.observe(TeamSide.LEFT, 900))
    }

    @Test
    fun oldVotesExpire() {
        val c = TeamSideConsensus()
        c.observe(TeamSide.LEFT, 0)
        c.observe(TeamSide.LEFT, 200)
        assertNull(c.observe(TeamSide.LEFT, 5_000))
    }

    @Test
    fun resetAllowsAnotherMatchToBeLearned() {
        val c = TeamSideConsensus()
        c.observe(TeamSide.LEFT, 0)
        c.observe(TeamSide.LEFT, 300)
        c.observe(TeamSide.LEFT, 600)
        c.reset()
        assertNull(c.observe(TeamSide.RIGHT, 700))
        assertNull(c.observe(TeamSide.RIGHT, 800))
        assertEquals(TeamSide.RIGHT, c.observe(TeamSide.RIGHT, 900))
    }
}
