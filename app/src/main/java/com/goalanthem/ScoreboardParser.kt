package com.goalanthem

import java.util.Locale
import kotlin.math.abs

/** A parsed reading from the full game screen. */
data class ScoreboardReading(
    val ourSide: TeamSide?,
    val score: MatchScore?,
    val rawText: String,
    val goalCelebrationMenuDetected: Boolean = false,
    val scoreAnchor: ScoreboardAnchor? = null
)

data class ScoreboardAnchor(val xFraction: Float, val yFraction: Float) {
    fun contains(x: Float, y: Float): Boolean =
        kotlin.math.abs(xFraction - x) <= 0.085f &&
            kotlin.math.abs(yFraction - y) <= 0.055f
}

data class OcrToken(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val cx: Float get() = (left + right) / 2f
    val cy: Float get() = (top + bottom) / 2f
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

/**
 * Finds BJK and the nearby score in full-screen OCR. If the label is missed
 * for a frame, a compact score pair can still be recovered from the upper HUD;
 * the service uses its previously confirmed BJK side and does not guess.
 */
object ScoreboardParser {
    var teamCodes: List<String> = listOf("BJK", "BESIKTAS", "BESIK")
    var teamNameParts: List<String> = listOf("BESIKTAS", "BESIK")

    private data class NumberToken(val token: OcrToken, val value: Int)
    private data class NumberPair(val left: NumberToken, val right: NumberToken, val rank: Float) {
        val centerX: Float get() = (left.token.cx + right.token.cx) / 2f
        val centerY: Float get() = (left.token.cy + right.token.cy) / 2f
    }

    fun parse(
        tokens: List<OcrToken>,
        cropWidth: Int,
        cropHeight: Int,
        rawText: String,
        expectedAnchor: ScoreboardAnchor? = null
    ): ScoreboardReading {
        if (cropWidth <= 0 || cropHeight <= 0) {
            return ScoreboardReading(
                null, null, rawText,
                GoalMomentCueDetector.isGoalCelebrationMenu(rawText)
            )
        }

        val expanded = tokens.flatMap { splitDashedScore(it) }
        val numbers = expanded.mapNotNull { token ->
            val value = asNumber(token.text) ?: return@mapNotNull null
            if (token.cy > cropHeight * 0.42f || token.cx > cropWidth * 0.92f) {
                return@mapNotNull null
            }
            NumberToken(token, value)
        }

        val teamCandidates = expanded.filter { isTeamToken(it.text) }
        val pairedTeam = teamCandidates.mapNotNull { candidate ->
            findTeamScorePair(candidate, numbers, cropWidth, cropHeight, expectedAnchor)
                ?.let { candidate to it }
        }.minByOrNull { (candidate, pair) ->
            pair.rank + candidate.cy * 0.01f
        }
        val team = pairedTeam?.first
        // Recover a score from the upper HUD if the BJK label's OCR box is
        // temporarily unreliable. Never infer the side from that fallback.
        val pair = pairedTeam?.second ?:
            findFallbackScorePair(numbers, cropWidth, cropHeight, expectedAnchor)

        val score = pair?.let { MatchScore(it.left.value, it.right.value) }
        val pairedScore = pairedTeam?.second
        val side = if (team != null && pairedScore != null) {
            when {
                team.cx < pairedScore.left.token.cx && team.cx < pairedScore.right.token.cx -> TeamSide.LEFT
                team.cx > pairedScore.left.token.cx && team.cx > pairedScore.right.token.cx -> TeamSide.RIGHT
                else -> null
            }
        } else {
            null
        }
        val trustedAnchor = pairedTeam?.second?.let {
            ScoreboardAnchor(it.centerX / cropWidth, it.centerY / cropHeight)
        }
        return ScoreboardReading(
            side, score, rawText,
            GoalMomentCueDetector.isGoalCelebrationMenu(rawText),
            trustedAnchor
        )
    }

    private fun findTeamScorePair(
        team: OcrToken,
        numbers: List<NumberToken>,
        width: Int,
        height: Int,
        expectedAnchor: ScoreboardAnchor?
    ): NumberPair? {
        val rowTolerance = maxOf(team.height * 1.8f, height * 0.025f)
        val aligned = numbers.filter { abs(it.token.cy - team.cy) <= rowTolerance }
        val maxGap = maxOf(width * 0.15f, 150f)
        val maxTeamDistance = width * 0.34f

        return bestPair(aligned, maxGap, rowTolerance, width, height, expectedAnchor) { left, right ->
            val leftSide = left.cx < team.cx
            val rightSide = right.cx < team.cx
            if (leftSide != rightSide) {
                null
            } else {
                val firstDistance = abs(left.cx - team.cx)
                val secondDistance = abs(right.cx - team.cx)
                val farthest = maxOf(firstDistance, secondDistance)
                if (farthest > maxTeamDistance) null
                else abs(left.cy - right.cy) * 2f +
                    abs(right.cx - left.cx) * 0.22f +
                    (firstDistance + secondDistance) * 0.12f
            }
        }
    }

    /** A fallback score pair only; it never assigns a team side. */
    private fun findFallbackScorePair(
        numbers: List<NumberToken>,
        width: Int,
        height: Int,
        expectedAnchor: ScoreboardAnchor?
    ): NumberPair? {
        val hudNumbers = numbers.filter {
            it.token.cx <= width * 0.72f && it.token.cy <= height * 0.30f
        }
        val maxGap = maxOf(width * 0.16f, 155f)
        val maxDy = maxOf(height * 0.025f, 24f)
        return bestPair(hudNumbers, maxGap, maxDy, width, height, expectedAnchor) { left, right ->
            abs(left.cy - right.cy) * 3f +
                abs(right.cx - left.cx) +
                ((left.token.cx + right.token.cx) / 2f) * 0.015f +
                ((left.token.cy + right.token.cy) / 2f) * 0.1f
        }
    }

    private fun bestPair(
        candidates: List<NumberToken>,
        maxGap: Float,
        maxDy: Float,
        width: Int,
        height: Int,
        expectedAnchor: ScoreboardAnchor?,
        rank: (OcrToken, OcrToken) -> Float?
    ): NumberPair? {
        var best: NumberPair? = null
        for (i in candidates.indices) {
            for (j in i + 1 until candidates.size) {
                val a = candidates[i]
                val b = candidates[j]
                val left = if (a.token.cx <= b.token.cx) a else b
                val right = if (a.token.cx <= b.token.cx) b else a
                val gap = right.token.cx - left.token.cx
                val verticalGap = abs(left.token.cy - right.token.cy)
                if (gap <= 0f || gap > maxGap || verticalGap > maxDy) continue
                if (expectedAnchor != null) {
                    val centerX = ((left.token.cx + right.token.cx) / 2f) / width
                    val centerY = ((left.token.cy + right.token.cy) / 2f) / height
                    if (!expectedAnchor.contains(centerX, centerY)) continue
                }
                val value = rank(left.token, right.token) ?: continue
                if (best == null || value < best.rank) best = NumberPair(left, right, value)
            }
        }
        return best
    }

    private val dashed = Regex("^([0-9OoIl|]{1,2})\\s*[-–—]\\s*([0-9OoIl|]{1,2})$")

    private fun splitDashedScore(token: OcrToken): List<OcrToken> {
        val match = dashed.matchEntire(token.text.trim()) ?: return listOf(token)
        val a = match.groupValues[1]
        val b = match.groupValues[2]
        val total = (a.length + 1 + b.length).toFloat()
        val width = (token.right - token.left).toFloat()
        val aRight = token.left + (width * a.length / total).toInt()
        val bLeft = token.right - (width * b.length / total).toInt()
        return listOf(token.copy(text = a, right = aRight), token.copy(text = b, left = bLeft))
    }

    private val lookalike = Regex("^[0-9OoIl|]{1,2}$")

    fun asNumber(text: String): Int? {
        val trimmed = text.trim()
        if (!lookalike.matches(trimmed)) return null
        val fixed = trimmed.replace('O', '0').replace('o', '0')
            .replace('I', '1').replace('l', '1').replace('|', '1')
        return fixed.toIntOrNull()?.takeIf { it in 0..30 }
    }

    fun isTeamToken(text: String): Boolean {
        val value = normalize(text)
        if (value.isEmpty()) return false
        if (teamNameParts.any { value.contains(it) }) return true
        return teamCodes.any { code ->
            value == code || (value.length in (code.length - 1)..(code.length + 1) &&
                editDistance(value, code) <= 1 && value.length >= 3)
        }
    }

    fun normalize(value: String): String {
        return value.uppercase(Locale.ROOT)
            .replace('İ', 'I').replace('Ş', 'S').replace('Ğ', 'G')
            .replace('Ü', 'U').replace('Ö', 'O').replace('Ç', 'C')
            .replace(Regex("[^A-Z0-9]"), "")
    }

    private fun editDistance(a: String, b: String): Int {
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            dp[i][j] = minOf(
                dp[i - 1][j] + 1,
                dp[i][j - 1] + 1,
                dp[i - 1][j - 1] + cost
            )
        }
        return dp[a.length][b.length]
    }
}
