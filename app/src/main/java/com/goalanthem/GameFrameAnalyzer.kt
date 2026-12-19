package com.goalanthem

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.sqrt

/** Frame-level signals sampled independently of the slower scoreboard OCR. */
data class FrameInsight(
    val changedPercent: Int,
    val averageDifference: Int,
    val sceneTransition: Boolean,
    val ballDetected: Boolean,
    val ballXPercent: Int?,
    val ballYPercent: Int?,
    val ballSpeedPixelsPerSecond: Int,
    val nearGoalMouth: Boolean,
    val possibleGoalMoment: Boolean,
    val analysisFps: Int
) {
    fun summary(): String {
        val motion = if (sceneTransition) "kamera/sahne kesmesi" else "oyun hareketi"
        val ball = if (ballDetected) {
            "top adayı x=" + ballXPercent + "% y=" + ballYPercent +
                "% hız=" + ballSpeedPixelsPerSecond + "px/sn"
        } else {
            "top adayı bulunamadı"
        }
        val goal = if (possibleGoalMoment) " • olası kale/ağ olayı" else ""
        return "Canlı analiz: " + analysisFps + " FPS • değişim %" +
            changedPercent + " • " + motion + " • " + ball + goal
    }
}

/**
 * Runs on a small full-screen sample at ~10 FPS, independently of OCR.
 * It measures scene motion and tracks compact bright objects as possible
 * ball candidates. A candidate is diagnostic only: a bright blob near an
 * edge is not enough to prove a goal or identify which team scored.
 */
class GameFrameAnalyzer {
    private data class Blob(val x: Float, val y: Float, val area: Int)

    private var previousLuma: IntArray? = null
    private var previousBall: Blob? = null
    private var previousFrameAt = 0L
    private var pendingEdgeShotAt = 0L
    private var lastGoalCandidateAt = 0L

    @Synchronized
    fun analyze(frame: Bitmap, nowMillis: Long): FrameInsight {
        val width = frame.width
        val height = frame.height
        if (width <= 0 || height <= 0) return emptyInsight()

        val pixels = IntArray(width * height)
        frame.getPixels(pixels, 0, width, 0, 0, width, height)
        val luma = IntArray(pixels.size) { index ->
            val color = pixels[index]
            (Color.red(color) * 299 + Color.green(color) * 587 +
                Color.blue(color) * 114) / 1000
        }

        val oldLuma = previousLuma
        var changedPercent = 0
        var averageDifference = 0
        var sceneTransition = false
        if (oldLuma != null && oldLuma.size == luma.size) {
            var changed = 0
            var totalDifference = 0
            for (i in luma.indices) {
                val difference = abs(luma[i] - oldLuma[i])
                totalDifference += difference
                if (difference >= PIXEL_CHANGE_THRESHOLD) changed++
            }
            changedPercent = changed * 100 / luma.size
            averageDifference = totalDifference / luma.size
            sceneTransition = changedPercent >= SCENE_CHANGE_PERCENT &&
                averageDifference >= SCENE_CHANGE_DIFFERENCE
        }
        previousLuma = luma

        val candidate = findBallCandidate(pixels, width, height)
        val elapsed = if (previousFrameAt == 0L) 0L else
            (nowMillis - previousFrameAt).coerceAtLeast(1L)
        val fps = if (elapsed > 0L) (1000L / elapsed).toInt().coerceIn(1, 60) else 0
        previousFrameAt = nowMillis

        val previous = previousBall
        val speed = if (candidate != null && previous != null && elapsed > 0L) {
            val dx = candidate.x - previous.x
            val dy = candidate.y - previous.y
            (sqrt(dx * dx + dy * dy) * 1000f / elapsed).toInt()
        } else 0

        // Goal-side diagnostics are not tied to left/right attack direction.
        // Consider whichever screen boundary is nearest on this camera frame.
        val nearGoal = candidate?.let {
            nearestEdgeDistance(it, width, height) <=
                minOf(width, height) * EDGE_PROXIMITY_FRACTION
        } ?: false

        val movingOutward = if (candidate != null && previous != null) {
            nearestEdgeDistance(candidate, width, height) <
                nearestEdgeDistance(previous, width, height) - 1.5f
        } else false

        if (nearGoal && movingOutward && speed >= MIN_SHOT_SPEED) {
            pendingEdgeShotAt = nowMillis
        }

        val edgeShotFollowedByChange = pendingEdgeShotAt != 0L &&
            nowMillis - pendingEdgeShotAt in 0L..EDGE_EVENT_WINDOW_MS &&
            (candidate == null || sceneTransition)
        val possibleGoalMoment = edgeShotFollowedByChange &&
            nowMillis - lastGoalCandidateAt >= GOAL_CANDIDATE_COOLDOWN_MS

        if (possibleGoalMoment) {
            lastGoalCandidateAt = nowMillis
            pendingEdgeShotAt = 0L
        } else if (pendingEdgeShotAt != 0L &&
            nowMillis - pendingEdgeShotAt > EDGE_EVENT_WINDOW_MS
        ) {
            pendingEdgeShotAt = 0L
        }

        previousBall = candidate
        return FrameInsight(
            changedPercent,
            averageDifference,
            sceneTransition,
            candidate != null,
            candidate?.let { (it.x * 100f / width).toInt() },
            candidate?.let { (it.y * 100f / height).toInt() },
            speed,
            nearGoal,
            possibleGoalMoment,
            fps
        )
    }

    private fun nearestEdgeDistance(blob: Blob, width: Int, height: Int): Float {
        return minOf(blob.x, width - 1f - blob.x, blob.y, height - 1f - blob.y)
    }

    private fun findBallCandidate(pixels: IntArray, width: Int, height: Int): Blob? {
        val size = pixels.size
        val mask = BooleanArray(size)
        val visited = BooleanArray(size)
        val queue = IntArray(size)
        val minY = (height * HUD_SKIP_FRACTION).toInt()

        for (y in minY until height) {
            val row = y * width
            for (x in 2 until width - 2) {
                val color = pixels[row + x]
                val red = Color.red(color)
                val green = Color.green(color)
                val blue = Color.blue(color)
                val maximum = maxOf(red, green, blue)
                val minimum = minOf(red, green, blue)
                mask[row + x] = minimum >= BALL_MIN_CHANNEL &&
                    maximum - minimum <= BALL_MAX_CHROMA
            }
        }

        var best: Blob? = null
        var bestScore = Float.MAX_VALUE
        for (start in 0 until size) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = width
            var minBlobY = height
            var maxX = -1
            var maxY = -1
            var sumX = 0
            var sumY = 0

            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                minX = minOf(minX, x)
                maxX = maxOf(maxX, x)
                minBlobY = minOf(minBlobY, y)
                maxY = maxOf(maxY, y)
                sumX += x
                sumY += y

                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 2 until width - 2 || ny !in minY until height) continue
                    val next = ny * width + nx
                    if (mask[next] && !visited[next]) {
                        visited[next] = true
                        if (tail < queue.size) queue[tail++] = next
                    }
                }
            }

            val blobWidth = maxX - minX + 1
            val blobHeight = maxY - minBlobY + 1
            if (tail !in MIN_BALL_AREA..MAX_BALL_AREA ||
                blobWidth > MAX_BALL_DIMENSION || blobHeight > MAX_BALL_DIMENSION
            ) continue

            val ratio = blobWidth.toFloat() / blobHeight.coerceAtLeast(1)
            if (ratio !in MIN_BALL_ASPECT..MAX_BALL_ASPECT) continue

            val candidate = Blob(sumX.toFloat() / tail, sumY.toFloat() / tail, tail)
            val old = previousBall
            val score = if (old == null) {
                abs(candidate.x - width / 2f) * 0.04f + candidate.area * 0.3f
            } else {
                val dx = candidate.x - old.x
                val dy = candidate.y - old.y
                sqrt(dx * dx + dy * dy) + candidate.area * 0.2f
            }
            if (score < bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    @Synchronized
    fun reset() {
        previousLuma = null
        previousBall = null
        previousFrameAt = 0L
        pendingEdgeShotAt = 0L
        lastGoalCandidateAt = 0L
    }

    private fun emptyInsight() = FrameInsight(
        0, 0, false, false, null, null, 0, false, false, 0
    )

    companion object {
        private const val PIXEL_CHANGE_THRESHOLD = 28
        private const val SCENE_CHANGE_PERCENT = 52
        private const val SCENE_CHANGE_DIFFERENCE = 34
        private const val HUD_SKIP_FRACTION = 0.12f
        private const val BALL_MIN_CHANNEL = 170
        private const val BALL_MAX_CHROMA = 55
        private const val MIN_BALL_AREA = 1
        private const val MAX_BALL_AREA = 14
        private const val MAX_BALL_DIMENSION = 6
        private const val MIN_BALL_ASPECT = 0.45f
        private const val MAX_BALL_ASPECT = 2.2f
        private const val EDGE_PROXIMITY_FRACTION = 0.09f
        private const val MIN_SHOT_SPEED = 70
        private const val EDGE_EVENT_WINDOW_MS = 450L
        private const val GOAL_CANDIDATE_COOLDOWN_MS = 3500L
    }
}
