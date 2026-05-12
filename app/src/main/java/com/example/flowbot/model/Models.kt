package com.example.flowbot.model

import android.graphics.Rect

data class LetterTile(
    val char: Char,
    val bounds: Rect
)

data class WordSlot(
    val rowIndex: Int,
    val length: Int,
    val filledLetters: MutableMap<Int, Char> = mutableMapOf()
) {
    val isSolved: Boolean get() = filledLetters.size == length
}

data class BoardState(
    val slots: List<WordSlot>,
    val availableTiles: List<LetterTile>
)

data class SolvedWord(
    val word: String,
    val tiles: List<LetterTile>,
    val matchedSlot: WordSlot
)