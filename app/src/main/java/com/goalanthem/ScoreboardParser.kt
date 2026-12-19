package com.goalanthem

import java.util.Locale

/** A parsed reading from the scoreboard area. */
data class ScoreboardReading(
    val ourSide: TeamSide?,
    val score: MatchScore?,
    val rawText: String
)

/** Android-independent OCR word box, so the parser can be unit tested on a PC. */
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
 * Turns OCR words into "which side is our team" + "what is the score".
 * Tolerant to the usual OCR slips: "0-1" read as one word, O/I read instead of 0/1,
 * and slightly wrong team codes (8JK, BJX ...).
 */
object ScoreboardParser {

    /** Words that identify the user's team in the scoreboard. */
    var teamCodes: List<String> = listOf("BJK")
    var teamNameParts: List<String> = listOf("BESIKT")

    fun parse(
        tokens: List<OcrToken>,
        cropWidth: Int,
        cropHeight: Int,
        rawText: String
    ): ScoreboardReading {
        val expanded = tokens.flatMap { splitDashedScore(it) }

        val numbers = expanded.mapNotNull { token ->
            val digits = asNumber(token.text) ?: return@mapNotNull null
            if (token.cy > cropHeight * 0.72f || token.cx > cropWidth * 0.85f) return@mapNotNull null
            token to digits
        }

        val team = expanded.firstOrNull { isTeamToken(it.text) }

        val chosen: List<Pair<OcrToken, Int>> = if (team != null) {
            val band = team.height * 1.6f
            numbers
                .filter { kotlin.math.abs(it.first.cy - team.cy) <= band }
                .sortedBy { kotlin.math.abs(it.first.cx - team.cx) }
                .take(2)
                .sortedBy { it.first.cx }
        } else {
            numbers.sortedBy { it.first.cx }.take(2)
        }

        val score = if (chosen.size == 2) MatchScore(chosen[0].second, chosen[1].second) else null

        val side = if (team != null && chosen.size == 2) {
            val a = chosen[0].first.cx
            val b = chosen[1].first.cx
            when {
                team.cx < a && team.cx < b -> TeamSide.LEFT
                team.cx > a && team.cx > b -> TeamSide.RIGHT
                else -> null // team name sits between the digits: ambiguous
            }
        } else {
            null
        }

        return ScoreboardReading(side, score, rawText)
    }

    private val dashed = Regex("^([0-9OoIl|]{1,2})\\s*[-–—]\\s*([0-9OoIl|]{1,2})$")

    /** "1-0" read as a single word becomes two number tokens with split boxes. */
    private fun splitDashedScore(token: OcrToken): List<OcrToken> {
        val match = dashed.matchEntire(token.text.trim()) ?: return listOf(token)
        val a = match.groupValues[1]
        val b = match.groupValues[2]
        val total = (a.length + 1 + b.length).toFloat()
        val width = (token.right - token.left).toFloat()
        val aRight = token.left + (width * a.length / total).toInt()
        val bLeft = token.right - (width * b.length / total).toInt()
        return listOf(
            token.copy(text = a, right = aRight),
            token.copy(text = b, left = bLeft)
        )
    }

    private val lookalike = Regex("^[0-9OoIl|]{1,2}$")

    /** Returns the score number for a word, or null if the word is not a score digit. */
    fun asNumber(text: String): Int? {
        val trimmed = text.trim()
        if (!lookalike.matches(trimmed)) return null
        val fixed = trimmed
            .replace('O', '0').replace('o', '0')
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
            dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
        }
        return dp[a.length][b.length]
    }
}
