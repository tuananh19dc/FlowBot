package com.flowbot.wordconnect.engine

// ═══════════════════════════════════════════════════════════════════
//  FILE: engine/Trie.kt
//  MODULE 3 (Part A): Optimised Prefix Tree for offline dictionary lookup.
//
//  Design choices:
//  • Children stored in a fixed 26-element array (O(1) char lookup vs HashMap).
//  • Each node is a plain object — no boxing overhead.
//  • isEndOfWord flag avoids separate "valid words" set.
//  • Compact memory: ~40 bytes/node; 170k-word English dict ≈ ~12 MB RAM.
// ═══════════════════════════════════════════════════════════════════

/** A single node in the Trie. */
private class TrieNode {
    // Index 0='A', 1='B', … 25='Z'
    val children: Array<TrieNode?> = arrayOfNulls(26)
    var isEndOfWord: Boolean = false
}

/**
 * Thread-safe read / single-thread-write Trie.
 *
 * All public methods are safe to call from any thread AFTER [buildComplete] is true.
 * The insert path is single-threaded (called only during dictionary loading).
 */
class Trie {

    private val root = TrieNode()

    /** Set to true by [DictionaryEngine] after all words are inserted. */
    @Volatile var buildComplete: Boolean = false
        private set

    /** Total words stored. */
    var wordCount: Int = 0
        private set

    // ─── Build ────────────────────────────────────────────────────

    /**
     * Insert a word into the Trie.
     * Must be called BEFORE [buildComplete] is set.
     * Word is normalised to uppercase; non-alpha chars are skipped.
     */
    fun insert(word: String) {
        if (word.isBlank()) return
        var node = root
        for (ch in word.uppercase()) {
            val idx = ch - 'A'
            if (idx < 0 || idx > 25) continue          // ignore non-alpha
            if (node.children[idx] == null) {
                node.children[idx] = TrieNode()
            }
            node = node.children[idx]!!
        }
        if (!node.isEndOfWord) {
            node.isEndOfWord = true
            wordCount++
        }
    }

    /** Called by [DictionaryEngine] to signal the Trie is ready for queries. */
    fun seal() { buildComplete = true }

    // ─── Query ────────────────────────────────────────────────────

    /**
     * Returns true if [word] exists as a complete entry in the dictionary.
     * O(k) where k = word length.
     */
    fun contains(word: String): Boolean {
        val node = traverse(word) ?: return false
        return node.isEndOfWord
    }

    /**
     * Returns true if any word in the dictionary starts with [prefix].
     * Used by the backtracking solver to prune dead branches early.
     * O(k) where k = prefix length.
     */
    fun hasPrefix(prefix: String): Boolean = traverse(prefix) != null

    /**
     * Collect ALL words that start with [prefix] and are exactly [targetLength] chars long.
     * Used by the solver when we already know how long the answer must be.
     *
     * @param prefix       Letters accumulated so far in the DFS path.
     * @param targetLength Exact length required (from the blank tile grid).
     * @param results      Accumulator list — caller passes in an empty mutable list.
     */
    fun wordsWithExactLength(
        prefix: String,
        targetLength: Int,
        results: MutableList<String>
    ) {
        val startNode = traverse(prefix) ?: return
        dfsExactLength(startNode, StringBuilder(prefix), targetLength, results)
    }

    // ─── Private helpers ──────────────────────────────────────────

    /** Walk the trie following [word]; return the final node or null if path doesn't exist. */
    private fun traverse(word: String): TrieNode? {
        var node = root
        for (ch in word.uppercase()) {
            val idx = ch - 'A'
            if (idx < 0 || idx > 25) return null
            node = node.children[idx] ?: return null
        }
        return node
    }

    /**
     * Depth-first search from [node], collecting words of exactly [targetLength].
     *
     * @param node         Current Trie node.
     * @param current      Characters accumulated on the path so far.
     * @param targetLength Target word length.
     * @param results      Output list.
     */
    private fun dfsExactLength(
        node: TrieNode,
        current: StringBuilder,
        targetLength: Int,
        results: MutableList<String>
    ) {
        val len = current.length

        // Prune: path already longer than target
        if (len > targetLength) return

        // Collect: exact length AND end-of-word marker
        if (len == targetLength && node.isEndOfWord) {
            results.add(current.toString())
            return   // no need to go deeper — children will exceed targetLength
        }

        // Recurse into children
        for (i in 0..25) {
            val child = node.children[i] ?: continue
            current.append('A' + i)
            dfsExactLength(child, current, targetLength, results)
            current.deleteCharAt(current.length - 1)
        }
    }
}
