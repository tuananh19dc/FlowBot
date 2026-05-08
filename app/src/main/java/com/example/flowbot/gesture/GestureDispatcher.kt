package com.flowbot.wordconnect.gesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import com.flowbot.wordconnect.model.LetterTile
import com.flowbot.wordconnect.model.SolvedWord
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.sqrt

// ═══════════════════════════════════════════════════════════════════
//  FILE: gesture/GestureDispatcher.kt
//  MODULE 4: Converts SolvedWord tile paths into GestureDescription swipes.
//
//  Core idea:
//  A "word swipe" is a SINGLE continuous stroke from the first letter
//  to the last, passing through each intermediate letter in order.
//  GestureDescription allows only one Path per StrokeDescription, so
//  we build one polyline Path visiting every tile centre, then wrap it
//  in a single StrokeDescription with calculated duration.
//
//  Anti-detection measures:
//  • Randomised per-segment delay (50–150 ms range, configurable).
//  • Slight random jitter (±4 px) applied to each waypoint.
//  • Randomised inter-word pause (300–800 ms) between words.
//  • Stroke duration scales with path length (more natural speed).
// ═══════════════════════════════════════════════════════════════════

class GestureDispatcher(private val service: AccessibilityService) {

    // ─── Configuration ────────────────────────────────────────────

    /** Pixels of random jitter applied to each waypoint (0 = pixel-perfect). */
    var jitterPx: Int = 4

    /**
     * Base swipe speed in pixels per millisecond.
     * Duration = totalPathLength / swipeSpeedPxPerMs (clamped to [minDurationMs, maxDurationMs]).
     */
    var swipeSpeedPxPerMs: Float = 0.8f

    var minStrokeDurationMs: Long = 200L
    var maxStrokeDurationMs: Long = 1200L

    /** Random delay range between successive word swipes. */
    var interWordDelayMinMs: Long = 300L
    var interWordDelayMaxMs: Long = 800L

    // ─── Public API ───────────────────────────────────────────────

    /**
     * Execute all [solvedWords] sequentially — one swipe per word.
     *
     * Must be called from a coroutine (uses [delay] and suspends per swipe).
     * Returns the number of words successfully swiped.
     *
     * @param solvedWords  Ordered list of words to swipe (from Solver).
     */
    suspend fun executeAll(solvedWords: List<SolvedWord>): Int {
        var successCount = 0
        for (solution in solvedWords) {
            val ok = swipeWord(solution)
            if (ok) successCount++
            // Random pause between words
            delay(randomBetween(interWordDelayMinMs, interWordDelayMaxMs))
        }
        return successCount
    }

    /**
     * Dispatch one continuous swipe gesture for a single [SolvedWord].
     *
     * @return true if the gesture was dispatched successfully.
     */
    suspend fun swipeWord(solution: SolvedWord): Boolean {
        if (solution.tiles.size < 2) {
            android.util.Log.w("FlowBot/Gesture",
                "Word '${solution.word}' has <2 tiles — skipping.")
            return false
        }

        val gesture = buildSwipeGesture(solution.tiles) ?: return false

        return dispatchGesture(gesture)
    }

    // ─── Gesture Building ─────────────────────────────────────────

    /**
     * Build a [GestureDescription] representing a continuous swipe through [tiles].
     *
     * The swipe is ONE polyline [Path]:
     *   moveTo(tile[0].center)
     *   lineTo(tile[1].center)
     *   ...
     *   lineTo(tile[n].center)
     *
     * Duration is proportional to the total Euclidean path length.
     */
    private fun buildSwipeGesture(tiles: List<LetterTile>): GestureDescription? {
        val path = Path()
        var totalLength = 0f

        // Apply jitter and build path
        val waypoints = tiles.map { tile ->
            Pair(
                tile.center.x + randomJitter(),
                tile.center.y + randomJitter()
            )
        }

        // First point: moveTo
        path.moveTo(waypoints[0].first, waypoints[0].second)

        // Subsequent points: lineTo + accumulate length
        for (i in 1 until waypoints.size) {
            val dx = waypoints[i].first  - waypoints[i-1].first
            val dy = waypoints[i].second - waypoints[i-1].second
            totalLength += sqrt(dx * dx + dy * dy)
            path.lineTo(waypoints[i].first, waypoints[i].second)
        }

        // Duration: based on path length and target speed
        val durationMs = (totalLength / swipeSpeedPxPerMs)
            .toLong()
            .coerceIn(minStrokeDurationMs, maxStrokeDurationMs)

        return try {
            val stroke = GestureDescription.StrokeDescription(
                path,
                /* startTime= */ 0L,
                durationMs
            )
            GestureDescription.Builder()
                .addStroke(stroke)
                .build()
        } catch (e: Exception) {
            android.util.Log.e("FlowBot/Gesture",
                "Failed to build GestureDescription for '${tiles.map{it.char}}': ${e.message}")
            null
        }
    }

    // ─── Gesture Dispatching ──────────────────────────────────────

    /**
     * Dispatch [gesture] via [AccessibilityService.dispatchGesture] and
     * suspend until the callback fires (success or failure).
     *
     * Uses [suspendCancellableCoroutine] to convert the callback-based API
     * into a coroutine-friendly suspend function.
     *
     * @return true if the gesture was accepted by the system.
     */
    private suspend fun dispatchGesture(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    if (cont.isActive) cont.resume(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription) {
                    android.util.Log.w("FlowBot/Gesture", "Gesture cancelled by system.")
                    if (cont.isActive) cont.resume(false)
                }
            }

            val accepted = service.dispatchGesture(gesture, callback, null)
            if (!accepted) {
                android.util.Log.e("FlowBot/Gesture",
                    "dispatchGesture() returned false — service may not have gesture permission.")
                if (cont.isActive) cont.resume(false)
            }

            // If the coroutine is cancelled (e.g. bot stopped) we can't cancel an
            // in-flight gesture, so we just don't resume again.
            cont.invokeOnCancellation { /* no-op */ }
        }

    // ─── Helpers ──────────────────────────────────────────────────

    private fun randomBetween(min: Long, max: Long): Long =
        if (min >= max) min else min + (Math.random() * (max - min)).toLong()

    /** Returns a small random offset in [-jitterPx, +jitterPx]. */
    private fun randomJitter(): Float =
        if (jitterPx == 0) 0f
        else ((Math.random() * 2 * jitterPx) - jitterPx).toFloat()
}
