package com.flowbot.wordconnect.engine

import android.content.res.Resources
import com.flowbot.wordconnect.model.BoardState
import com.flowbot.wordconnect.model.LetterTile
import com.flowbot.wordconnect.model.SolvedWord
import com.flowbot.wordconnect.model.WordSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

// ═══════════════════════════════════════════════════════════════════
//  FILE: engine/DictionaryEngine.kt
//  MODULE 3 (Part B): Loads dictionary into Trie; runs backtracking solver.
//
//  Solver contract:
//  Input  → List<Char> (available letters), List<Int> (required lengths)
//  Output → List<SolvedWord> sorted by (slot index, word)
//
//  Algorithm: Permutation-backtracking with Trie prefix pruning.
//  Worst-case: O(n! * k) where n=letter count, k=word length.
//  In practice the Trie prunes ~99% of branches after 2-3 chars.
// ═══════════════════════════════════════════════════════════════════

class DictionaryEngine(private val resources: Resources) {

    val trie = Trie()

    // ─── Initialisation ───────────────────────────────────────────

    /**
     * Load dictionary from [res/raw/dictionary.txt] into the Trie.
     *
     * File format: one lowercase/uppercase word per line.
     * Lines starting with '#' are treated as comments and skipped.
     *
     * Must be called ONCE from a background coroutine (IO dispatcher)
     * before [solve] is invoked.
     *
     * @param rawResId  e.g. R.raw.dictionary
     * @param minLength Discard words shorter than this (default 2 — keeps "OW", "ON" etc.)
     * @param maxLength Discard words longer than this (default 12 — covers all typical games)
     */
    suspend fun loadDictionary(
        rawResId: Int,
        minLength: Int = 2,
        maxLength: Int = 12
    ) = withContext(Dispatchers.IO) {
        val stream = resources.openRawResource(rawResId)
        BufferedReader(InputStreamReader(stream)).use { reader ->
            reader.lineSequence()
                .filter { line ->
                    line.isNotBlank() &&
                    !line.startsWith('#') &&
                    line.length in minLength..maxLength
                }
                .forEach { line -> trie.insert(line.trim()) }
        }
        trie.seal()
    }

    // ─── Solver entry point ───────────────────────────────────────

    /**
     * Solve the entire [board] — find a valid word for each unsolved [WordSlot].
     *
     * Returns a list of [SolvedWord]s.  One solution per slot (the first found).
     * If a slot has no solution given the available letters, it is omitted.
     *
     * This function is CPU-intensive and must be called on a background dispatcher.
     * The caller (AccessibilityService) should use `withContext(Dispatchers.Default)`.
     *
     * @param board The current parsed board state.
     * @return      Ordered list of solutions ready for gesture dispatch.
     */
    fun solve(board: BoardState): List<SolvedWord> {
        check(trie.buildComplete) { "Dictionary not loaded yet — call loadDictionary() first." }

        val solutions = mutableListOf<SolvedWord>()
        val remainingTiles = board.availableTiles.toMutableList()

        for (slot in board.slots) {
            if (slot.isSolved) continue

            val solution = findWordForSlot(slot, remainingTiles, board)
            if (solution != null) {
                solutions.add(solution)
                // Remove used tiles so they can't be reused for the next slot
                // (some games allow reuse — remove this block if needed)
                solution.tiles.forEach { usedTile ->
                    remainingTiles.remove(usedTile)
                }
            }
        }

        return solutions
    }

    // ─── Core backtracking ────────────────────────────────────────

    /**
     * Find a word for a single [slot] using the given [availableTiles].
     *
     * Strategy:
     * 1. Pre-filter tiles to only those matching any known partial letters in the slot.
     * 2. Run DFS/backtracking, pruning via [Trie.hasPrefix].
     * 3. On first complete word that matches [slot.length], return it.
     */
    private fun findWordForSlot(
        slot: WordSlot,
        availableTiles: List<LetterTile>,
        board: BoardState
    ): SolvedWord? {
        val target = slot.length
        val usedFlags = BooleanArray(availableTiles.size) { false }
        val pathTiles = mutableListOf<LetterTile>()

        fun backtrack(depth: Int, currentWord: StringBuilder): SolvedWord? {
            // ── Pruning: current prefix not in Trie → dead branch ──
            if (depth > 0 && !trie.hasPrefix(currentWord.toString())) return null

            // ── Check slot's pre-filled constraints at this depth ──
            //    e.g. if slot.filledLetters[0]='O', first char must be 'O'
            val knownChar = slot.filledLetters[depth - 1]
            if (depth > 0 && knownChar != null && currentWord.last() != knownChar) return null

            // ── Success condition ──
            if (depth == target) {
                if (trie.contains(currentWord.toString())) {
                    return SolvedWord(
                        word = currentWord.toString(),
                        tiles = pathTiles.toList(),
                        matchedSlot = slot
                    )
                }
                return null
            }

            // ── Recurse: try each unused tile ──
            for (i in availableTiles.indices) {
                if (usedFlags[i]) continue

                val tile = availableTiles[i]
                val ch = tile.char

                // Apply slot constraint for this position
                val requiredChar = slot.filledLetters[depth]
                if (requiredChar != null && ch != requiredChar) continue

                usedFlags[i] = true
                pathTiles.add(tile)
                currentWord.append(ch)

                val result = backtrack(depth + 1, currentWord)
                if (result != null) return result   // ← First solution wins; remove for ALL solutions

                // Undo
                usedFlags[i] = false
                pathTiles.removeAt(pathTiles.size - 1)
                currentWord.deleteCharAt(currentWord.length - 1)
            }

            return null
        }

        return backtrack(0, StringBuilder())
    }

    // ─── Utility: find ALL words of a given length ─────────────────

    /**
     * Alternative solver: generates ALL valid words of [length] from [chars].
     * Useful for bonus-word discovery (words not required by the board).
     *
     * @param chars  Available characters (may contain duplicates).
     * @param length Exact word length required.
     * @return       Alphabetically sorted list of valid words.
     */
    fun findAllWords(chars: List<Char>, length: Int): List<String> {
        check(trie.buildComplete) { "Dictionary not loaded yet." }

        val results = mutableListOf<String>()
        val usedFlags = BooleanArray(chars.size) { false }

        fun backtrack(depth: Int, current: StringBuilder) {
            if (!trie.hasPrefix(current.toString())) return

            if (depth == length) {
                if (trie.contains(current.toString())) {
                    results.add(current.toString())
                }
                return
            }

            for (i in chars.indices) {
                if (usedFlags[i]) continue
                usedFlags[i] = true
                current.append(chars[i])
                backtrack(depth + 1, current)
                current.deleteCharAt(current.length - 1)
                usedFlags[i] = false
            }
        }

        backtrack(0, StringBuilder())
        return results.distinct().sorted()
    }
}
