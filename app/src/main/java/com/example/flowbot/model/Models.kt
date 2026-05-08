package com.flowbot.wordconnect.model

import android.graphics.PointF
import android.graphics.Rect

// ═══════════════════════════════════════════════════════════════════
//  FILE: model/Models.kt
//  PURPOSE: Shared data classes used across all FlowBot modules.
// ═══════════════════════════════════════════════════════════════════

/**
 * A single letter tile detected on-screen, with its absolute screen coordinates.
 *
 * @param char   The letter character (always uppercase internally).
 * @param bounds The absolute screen [Rect] of this tile (used for gesture targeting).
 * @param center Convenience pre-computed centre point of [bounds].
 * @param index  Positional index within the letter wheel (0-based, clockwise from top).
 */
data class LetterTile(
    val char: Char,
    val bounds: Rect,
    val center: PointF = PointF(bounds.exactCenterX(), bounds.exactCenterY()),
    val index: Int = 0
)

/**
 * Describes one "answer slot row" in the blank-tile grid (Region 1).
 *
 * Each row = one word the player must find.
 * [length] tells the Solver exactly how long the answer must be.
 * [filledLetters] accumulates chars already revealed (e.g. from a hint).
 */
data class WordSlot(
    val rowIndex: Int,
    val length: Int,
    val filledLetters: MutableMap<Int, Char> = mutableMapOf()
) {
    /** Returns true when all positions are filled (word already solved). */
    val isSolved: Boolean get() = filledLetters.size == length

    /**
     * Generates a regex-style pattern for partial matching.
     * Unfilled positions = '.' (any char), filled = the known char.
     * Example: length=3, filled={0:'O'} → "O.."
     */
    fun toPattern(): String = (0 until length).map { filledLetters[it] ?: '.' }.joinToString("")
}

/**
 * The complete parsed state of one game board, ready to hand to the Solver.
 *
 * @param slots         Word slots extracted from Region 1 (blank tiles area).
 * @param availableTiles Letter tiles extracted from Region 2 (the letter wheel).
 * @param gamePackage   Package name of the detected game (for multi-game support).
 */
data class BoardState(
    val slots: List<WordSlot>,
    val availableTiles: List<LetterTile>,
    val gamePackage: String = "com.wordconnect.free"
) {
    /** Quick-access set of available chars (may contain duplicates via list). */
    val availableChars: List<Char> get() = availableTiles.map { it.char }

    /** Required word lengths, sorted ascending. */
    val requiredLengths: List<Int> get() = slots
        .filter { !it.isSolved }
        .map { it.length }
        .sorted()
}

/**
 * A solved word together with the ordered list of [LetterTile]s to swipe through.
 *
 * @param word       The matched dictionary word (uppercase).
 * @param tiles      Ordered sequence of tiles forming this word (defines swipe path).
 * @param matchedSlot The [WordSlot] this solution fills.
 */
data class SolvedWord(
    val word: String,
    val tiles: List<LetterTile>,
    val matchedSlot: WordSlot
)

/**
 * Region of Interest — an area on screen defined by the user via the floating panel.
 *
 * @param rect   Absolute screen coordinates of this region.
 * @param label  Human-readable label ("BLANK_GRID" or "LETTER_WHEEL").
 */
data class RegionOfInterest(
    val rect: Rect,
    val label: String
) {
    companion object {
        const val LABEL_BLANK_GRID    = "BLANK_GRID"    // Region 1 (top)
        const val LABEL_LETTER_WHEEL  = "LETTER_WHEEL"  // Region 2 (bottom)
    }

    /** Returns true if the given [Rect] has meaningful overlap with this ROI. */
    fun contains(other: Rect): Boolean = Rect.intersects(rect, other)

    /** Returns true if a point lies within this ROI. */
    fun contains(x: Int, y: Int): Boolean = rect.contains(x, y)
}

/**
 * Bot runtime state, held in a singleton and observed by the UI.
 */
enum class BotState {
    IDLE,           // Not running
    SCANNING,       // Reading screen / dumping node tree
    SOLVING,        // Dictionary engine working
    EXECUTING,      // Dispatching gestures
    PAUSED,         // User pressed pause
    ERROR           // Unrecoverable error — check [BotSession.lastError]
}

/**
 * Accumulates stats for the current bot session (displayed on the floating panel).
 */
data class BotSession(
    var wordsFound: Int = 0,
    var wordsSwiped: Int = 0,
    var boardsCompleted: Int = 0,
    var gestureErrors: Int = 0,
    var lastError: String? = null,
    var startTimeMs: Long = System.currentTimeMillis()
) {
    val elapsedSeconds: Long get() = (System.currentTimeMillis() - startTimeMs) / 1000
}
