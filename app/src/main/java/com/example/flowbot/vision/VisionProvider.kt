package com.flowbot.wordconnect.vision

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.flowbot.wordconnect.model.BoardState
import com.flowbot.wordconnect.model.LetterTile
import com.flowbot.wordconnect.model.RegionOfInterest
import com.flowbot.wordconnect.model.WordSlot

// ═══════════════════════════════════════════════════════════════════
//  FILE: vision/VisionInterface.kt + NodeScanner.kt
//  MODULE 2: Screen scanning & character extraction.
//
//  Two-tier design:
//  ┌─────────────────────────────────────────────────────────────┐
//  │  Tier 1 (PRIMARY)   — AccessibilityNodeInfo tree dump       │
//  │  Tier 2 (FALLBACK)  — OpenCV matchTemplate on screenshot    │
//  └─────────────────────────────────────────────────────────────┘
//  The [VisionProvider] interface decouples the two implementations.
// ═══════════════════════════════════════════════════════════════════

// ─── Vision Provider Interface ────────────────────────────────────

/**
 * Contract for any screen-reading strategy.
 * Implement [AccessibilityNodeScanner] for Tier 1 (default).
 * Implement [OpenCvVisionProvider] for Tier 2 (canvas-based games).
 */
interface VisionProvider {
    /**
     * Extract the full board state from the current screen.
     *
     * @param roiGrid   Region of Interest for the blank tile grid (Region 1 / top).
     * @param roiWheel  Region of Interest for the letter wheel (Region 2 / bottom).
     * @return          Parsed [BoardState] or null if extraction failed.
     */
    fun extractBoard(roiGrid: RegionOfInterest, roiWheel: RegionOfInterest): BoardState?
}

// ─── Tier 1: Accessibility Node Scanner ───────────────────────────

/**
 * PRIMARY vision strategy using AccessibilityNodeInfo.
 *
 * HOW IT WORKS:
 * 1. We receive the root [AccessibilityNodeInfo] from the service.
 * 2. We DFS-traverse the tree, collecting nodes whose [Rect] falls inside
 *    either ROI and whose text is a single alphabetic character.
 * 3. Nodes inside roiGrid  → interpreted as blank-tile slots (we count them).
 * 4. Nodes inside roiWheel → interpreted as available letter tiles.
 *
 * LIMITATION: Games using Canvas/GL rendering (no View hierarchy) return
 * an empty or near-empty node tree.  In that case [extractBoard] returns
 * null, triggering the OpenCV fallback.
 */
class AccessibilityNodeScanner(
    private var rootNode: AccessibilityNodeInfo?
) : VisionProvider {

    /** Update the root node reference when a new window/content event fires. */
    fun updateRoot(node: AccessibilityNodeInfo?) {
        rootNode = node
    }

    override fun extractBoard(
        roiGrid: RegionOfInterest,
        roiWheel: RegionOfInterest
    ): BoardState? {
        val root = rootNode ?: return null

        val gridNodes  = mutableListOf<AccessibilityNodeInfo>()
        val wheelNodes = mutableListOf<AccessibilityNodeInfo>()

        // ── Traverse the entire node tree ──
        collectNodes(root, roiGrid, roiWheel, gridNodes, wheelNodes)

        // ── Sanity check: if both lists are empty the game uses Canvas → fallback ──
        if (gridNodes.isEmpty() && wheelNodes.isEmpty()) {
            return null  // Signal to caller: use VisionFallback
        }

        val slots = buildWordSlots(gridNodes)
        val tiles = buildLetterTiles(wheelNodes)

        if (tiles.isEmpty()) return null  // Nothing actionable

        return BoardState(slots = slots, availableTiles = tiles)
    }

    // ─── Private helpers ──────────────────────────────────────────

    /**
     * Recursive DFS traversal of the AccessibilityNodeInfo tree.
     *
     * Nodes are collected only if their screen bounds intersect a ROI AND
     * their text is meaningful (single alpha char or non-empty for grid slots).
     *
     * Important: always call [AccessibilityNodeInfo.recycle] on nodes you
     * obtained via getChild() when done — memory leak otherwise on older APIs.
     */
    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        roiGrid: RegionOfInterest,
        roiWheel: RegionOfInterest,
        gridOut: MutableList<AccessibilityNodeInfo>,
        wheelOut: MutableList<AccessibilityNodeInfo>
    ) {
        if (node == null) return

        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val text = node.text?.toString() ?: ""

        // ── Check if this node belongs to Region 1 (blank grid) ──
        if (roiGrid.contains(bounds)) {
            // Grid nodes may be blank (empty text) — we still count them as slots
            gridOut.add(node)
        }

        // ── Check if this node belongs to Region 2 (letter wheel) ──
        if (roiWheel.contains(bounds) && text.length == 1 && text[0].isLetter()) {
            wheelOut.add(node)
        }

        // ── Recurse into children ──
        for (i in 0 until node.childCount) {
            try {
                val child = node.getChild(i)
                collectNodes(child, roiGrid, roiWheel, gridOut, wheelOut)
                // NOTE: Do NOT recycle 'child' here if you keep a reference in the lists.
                // Recycle only ephemeral nodes you don't retain.
            } catch (e: Exception) {
                // getChild() can throw if the tree mutates during traversal
                // (e.g. animation or rapid screen change). Silently skip.
            }
        }
    }

    /**
     * Convert raw [AccessibilityNodeInfo] grid nodes into [WordSlot]s.
     *
     * Heuristic: nodes are grouped into rows by their Y-coordinate band.
     * Each row becomes one [WordSlot] whose length = number of nodes in that row.
     */
    private fun buildWordSlots(gridNodes: List<AccessibilityNodeInfo>): List<WordSlot> {
        if (gridNodes.isEmpty()) return emptyList()

        val slots = mutableListOf<WordSlot>()
        val bounds = Rect()

        // Group by approximate Y centre (±30 px tolerance for same row)
        val rows = mutableMapOf<Int, MutableList<AccessibilityNodeInfo>>()
        for (node in gridNodes) {
            node.getBoundsInScreen(bounds)
            val cy = bounds.exactCenterY().toInt()
            val rowKey = rows.keys.firstOrNull { kotlin.math.abs(it - cy) < 30 } ?: cy
            rows.getOrPut(rowKey) { mutableListOf() }.add(node)
        }

        // Sort rows top-to-bottom; each row = one word slot
        rows.keys.sorted().forEachIndexed { rowIdx, rowKey ->
            val rowNodes = rows[rowKey]!!

            // Read pre-filled letters (green/highlighted tiles already solved)
            val filledMap = mutableMapOf<Int, Char>()
            rowNodes.sortedBy { n ->
                val b = Rect(); n.getBoundsInScreen(b); b.left
            }.forEachIndexed { colIdx, n ->
                val t = n.text?.toString() ?: ""
                if (t.length == 1 && t[0].isLetter()) {
                    filledMap[colIdx] = t[0].uppercaseChar()
                }
            }

            slots.add(
                WordSlot(
                    rowIndex = rowIdx,
                    length = rowNodes.size,
                    filledLetters = filledMap
                )
            )
        }

        return slots
    }

    /**
     * Convert raw wheel [AccessibilityNodeInfo] nodes into [LetterTile]s.
     *
     * Each node with a single alphabetic text character becomes one [LetterTile].
     * Tiles are indexed clockwise from the topmost tile (index 0).
     */
    private fun buildLetterTiles(wheelNodes: List<AccessibilityNodeInfo>): List<LetterTile> {
        val bounds = Rect()

        // Sort by angle from wheel centre (clockwise from top = 12 o'clock)
        val withBounds = wheelNodes.mapNotNull { node ->
            node.getBoundsInScreen(bounds)
            val text = node.text?.toString() ?: return@mapNotNull null
            if (text.length != 1 || !text[0].isLetter()) return@mapNotNull null
            Pair(node, Rect(bounds))
        }

        // Compute wheel centre as average of all tile centres
        val cx = withBounds.map { it.second.exactCenterX() }.average().toFloat()
        val cy = withBounds.map { it.second.exactCenterY() }.average().toFloat()

        // Sort clockwise by atan2 angle (0 = top, increasing clockwise)
        val sorted = withBounds.sortedBy { (_, b) ->
            val dx = b.exactCenterX() - cx
            val dy = b.exactCenterY() - cy
            // atan2 normally 0=right; we shift -PI/2 so 0=top, then normalise to [0, 2PI)
            var angle = Math.atan2(dy.toDouble(), dx.toDouble()) + Math.PI / 2
            if (angle < 0) angle += 2 * Math.PI
            angle
        }

        return sorted.mapIndexed { idx, (node, b) ->
            LetterTile(
                char = node.text.toString()[0].uppercaseChar(),
                bounds = b,
                index = idx
            )
        }
    }
}

// ─── Tier 2: OpenCV Vision Fallback ───────────────────────────────

/**
 * FALLBACK vision strategy for games using Canvas/OpenGL rendering
 * (where the AccessibilityNodeInfo tree has no text content).
 *
 * ╔══════════════════════════════════════════════════════════════╗
 * ║  PLACEHOLDER — OpenCV Integration Point                     ║
 * ║                                                              ║
 * ║  TO IMPLEMENT:                                               ║
 * ║  1. Add dependency in build.gradle:                         ║
 * ║       implementation 'org.opencv:opencv-android:4.8.0'      ║
 * ║                                                              ║
 * ║  2. In extractBoard():                                       ║
 * ║     a. Capture screenshot via MediaProjection API           ║
 * ║        (requires FOREGROUND_SERVICE + user consent prompt)   ║
 * ║     b. Crop to roiGrid.rect  → Mat gridMat                  ║
 * ║        Crop to roiWheel.rect → Mat wheelMat                 ║
 * ║     c. For each character template in assets/templates/:     ║
 * ║          Imgproc.matchTemplate(wheelMat, template, result,   ║
 * ║              Imgproc.TM_CCOEFF_NORMED)                      ║
 * ║          Core.minMaxLoc(result) → if maxVal > 0.8 → match   ║
 * ║          Record (char, location) pair                        ║
 * ║     d. Convert pixel locations → LetterTile with Rect        ║
 * ║     e. For blank grid: detect empty rounded-rect tiles by    ║
 * ║        contour detection (Imgproc.findContours) → count per  ║
 * ║        row → build WordSlot list                             ║
 * ║                                                              ║
 * ║  TEMPLATE ASSETS:                                            ║
 * ║  Store 26 PNG crops (A.png … Z.png) of each letter as it    ║
 * ║  appears in the target game's font, at 1x resolution.        ║
 * ║  Capture them once per game version.                         ║
 * ╚══════════════════════════════════════════════════════════════╝
 */
class OpenCvVisionProvider : VisionProvider {

    /**
     * [PLACEHOLDER] Extract board via screenshot + OpenCV template matching.
     *
     * Returns null until OpenCV integration is complete.
     * The [WordConnectAccessibilityService] logs a warning when this returns null.
     */
    override fun extractBoard(
        roiGrid: RegionOfInterest,
        roiWheel: RegionOfInterest
    ): BoardState? {
        // TODO: Implement OpenCV matchTemplate pipeline (see Javadoc above).
        //
        // Step 1: captureScreenshot() → Bitmap
        // Step 2: cropToBitmap(bitmap, roiGrid.rect) → Mat
        // Step 3: cropToBitmap(bitmap, roiWheel.rect) → Mat
        // Step 4: runTemplateMatching(wheelMat) → List<Pair<Char, Rect>>
        // Step 5: buildWordSlots via contour counting on gridMat
        // Step 6: Return BoardState(slots, tiles)

        android.util.Log.w("FlowBot/Vision", "OpenCV fallback not yet implemented — returning null.")
        return null
    }

    // ── Stub helpers (uncomment and implement when adding OpenCV) ──

    // private fun captureScreenshot(): Bitmap? { ... }
    // private fun Bitmap.cropToMat(rect: Rect): org.opencv.core.Mat { ... }
    // private fun runTemplateMatching(mat: org.opencv.core.Mat): List<Pair<Char, Rect>> { ... }
    // private fun countBlankSlots(mat: org.opencv.core.Mat): List<WordSlot> { ... }
}
