package com.goalanthem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreboardParserTest {
    private fun t(text: String, x: Int, y: Int = 50, w: Int = 60, h: Int = 30) =
        OcrToken(text, x, y, x + w, y + h)

    private fun parse(vararg tokens: OcrToken) =
        ScoreboardParser.parse(tokens.toList(), 800, 450, "")

    @Test
    fun goalCelebrationMenuIsDetectedWithoutGuessingTheScorer() {
        val reading = ScoreboardParser.parse(
            emptyList(), 800, 450, "Atla  Gol Sevinci"
        )
        assertTrue(reading.goalCelebrationMenuDetected)
        assertNull(reading.ourSide)
        assertNull(reading.score)
    }

    @Test
    fun unrelatedMenuTextIsNotAGoalCue() {
        val reading = ScoreboardParser.parse(
            emptyList(), 800, 450, "Devam Et  Tekrar Oynat"
        )
        assertTrue(!reading.goalCelebrationMenuDetected)
    }

    @Test
    fun bjkOnLeft() {
        val r = parse(t("BJK", 20), t("1", 160), t("0", 240), t("GAL", 320))
        assertEquals(TeamSide.LEFT, r.ourSide)
        assertEquals(MatchScore(1, 0), r.score)
    }

    @Test
    fun trustedScoreAnchorComesOnlyFromBjkAndItsPairedScore() {
        val reading = parse(t("BJK", 20), t("1", 160), t("0", 240), t("GAL", 320))
        assertEquals(ScoreboardAnchor(230f / 800f, 65f / 450f), reading.scoreAnchor)
    }

    @Test
    fun bjkOnRight() {
        val r = parse(t("GAL", 20), t("2", 160), t("1", 240), t("BJK", 320))
        assertEquals(TeamSide.RIGHT, r.ourSide)
        assertEquals(MatchScore(2, 1), r.score)
    }

    @Test
    fun dashedScoreReadAsOneWord() {
        val r = parse(t("BJK", 20), t("1-0", 150, w = 120), t("GAL", 320))
        assertEquals(TeamSide.LEFT, r.ourSide)
        assertEquals(MatchScore(1, 0), r.score)
    }

    @Test
    fun lookalikeDigitsAreFixed() {
        val r = parse(t("BJK", 20), t("O", 160), t("l", 240), t("GAL", 320))
        assertEquals(MatchScore(0, 1), r.score)
    }

    @Test
    fun slightlyMisreadTeamCodeStillMatches() {
        val r = parse(t("8JK", 20), t("0", 160), t("0", 240), t("GAL", 320))
        assertEquals(TeamSide.LEFT, r.ourSide)
    }

    @Test
    fun fullClubNameMatches() {
        val r = parse(
            t("BEŞİKTAŞ".replace(" ", ""), 20, w = 140),
            t("0", 200),
            t("0", 280),
            t("GALATASARAY", 350, w = 200)
        )
        assertEquals(TeamSide.LEFT, r.ourSide)
    }

    @Test
    fun otherTeamIsNotMatched() {
        val r = parse(t("BAR", 20), t("0", 160), t("0", 240), t("RMA", 320))
        assertNull(r.ourSide)
    }

    @Test
    fun matchClockIsNotTakenAsScore() {
        val r = parse(t("BJK", 20), t("1", 160), t("0", 240), t("GAL", 320), t("12:34", 420))
        assertEquals(MatchScore(1, 0), r.score)
    }

    @Test
    fun distantTextOnAnotherRowIsIgnored() {
        val r = parse(t("BJK", 20), t("1", 160), t("0", 240), t("7", 100, y = 300))
        assertEquals(MatchScore(1, 0), r.score)
    }

    @Test
    fun missingScoreGivesNullScore() {
        val r = parse(t("BJK", 20))
        assertNull(r.score)
        assertTrue(r.ourSide == null)
    }

    @Test
    fun scoreCanBeReadWhenBjkLabelIsTemporarilyMissing() {
        val r = parse(t("1", 160), t("0", 240), t("7", 100, y = 300))
        assertNull(r.ourSide)
        assertEquals(MatchScore(1, 0), r.score)
    }

    @Test
    fun scoreCanBeRecoveredWhenBjkLabelIsPresentButNotAligned() {
        val reading = parse(
            t("BJK", 20, y = 20),
            t("1", 150, y = 115),
            t("0", 220, y = 115)
        )
        assertEquals(MatchScore(1, 0), reading.score)
        assertNull(reading.ourSide)
    }

    @Test
    fun partialBesikNameCanIdentifyTheTeamToken() {
        val reading = parse(
            t("BESIK", 20),
            t("0", 160),
            t("0", 240)
        )
        assertEquals(TeamSide.LEFT, reading.ourSide)
    }


    @Test
    fun anchoredFallbackIgnoresACloserUnrelatedHudNumberPair() {
        val anchor = ScoreboardAnchor(0.2875f, 0.2333f)
        val reading = ScoreboardParser.parse(
            listOf(
                t("1", 160, y = 90),
                t("0", 240, y = 90),
                t("8", 430, y = 20),
                t("3", 500, y = 20)
            ),
            800, 450, "", anchor
        )
        assertEquals(MatchScore(1, 0), reading.score)
        assertNull(reading.ourSide)
    }

    @Test
    fun anchoredFallbackRejectsNumbersOutsideTheVerifiedScoreArea() {
        val anchor = ScoreboardAnchor(0.2875f, 0.2333f)
        val reading = ScoreboardParser.parse(
            listOf(t("8", 430, y = 20), t("3", 500, y = 20)),
            800, 450, "", anchor
        )
        assertNull(reading.score)
    }

    @Test
    fun unrelatedNumbersOnPitchAreIgnoredByFallback() {
        val r = parse(t("8", 80, y = 300), t("3", 150, y = 300))
        assertNull(r.ourSide)
        assertNull(r.score)
    }
}
