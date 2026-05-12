package com.example.flowbot.engine

import android.content.Context
import android.util.Log
import com.example.flowbot.model.LetterTile
import java.io.BufferedReader
import java.io.InputStreamReader

class DictionaryEngine(private val context: Context) {
    private val dictionary = mutableSetOf<String>()

    /**
     * Nạp từ điển từ thư mục assets.
     * Tool sẽ nạp toàn bộ vào HashSet để việc check từ có tốc độ O(1).
     */
    fun loadDictionary(fileName: String = "words.txt") {
        dictionary.clear()
        try {
            val inputStream = context.assets.open(fileName)
            val reader = BufferedReader(InputStreamReader(inputStream))
            reader.forEachLine { word ->
                val trimmed = word.trim().uppercase()
                // Chỉ nạp từ có nghĩa (game thường từ 2 hoặc 3 chữ cái trở lên)
                if (trimmed.isNotEmpty()) {
                    dictionary.add(trimmed)
                }
            }
            Log.i("FlowBot_Engine", "📚 Bộ não đã sẵn sàng với ${dictionary.size} từ vựng.")
        } catch (e: Exception) {
            Log.e("FlowBot_Engine", "❌ Lỗi: Không tìm thấy file từ điển $fileName.")
        }
    }

    /**
     * 🧠 THUẬT TOÁN NÂNG CẤP: Tìm từ có lọc theo giới hạn của Lưới (Region 1).
     * @param minLength: Độ dài từ ngắn nhất tìm thấy trên lưới.
     * @param maxLength: Độ dài từ dài nhất tìm thấy trên lưới.
     */
    fun findAllValidWords(tiles: List<LetterTile>, minLength: Int, maxLength: Int): List<String> {
        val availableChars = tiles.map { it.char }
        val validWords = mutableListOf<String>()

        Log.d("FlowBot_Engine", "⚙️ Đang lọc từ điển trong khoảng [$minLength - $maxLength] chữ cái...")

        for (word in dictionary) {
            // CHIẾN THUẬT LỌC 3 LỚP:
            // 1. Độ dài từ phải nằm trong khoảng Lưới cho phép (Min-Max từ Region 1).
            // 2. Độ dài từ không được vượt quá số lượng chữ cái hiện có trên mâm.
            // 3. Phải ghép được từ các chữ cái đang có.
            if (word.length in minLength..maxLength && word.length <= availableChars.size) {
                if (canFormWord(word, availableChars)) {
                    validWords.add(word)
                }
            }
        }

        // Sắp xếp: Từ ngắn vuốt trước, dài vuốt sau (hoặc ngược lại tùy bro muốn).
        return validWords.sortedWith(compareBy({ it.length }, { it }))
    }

    /**
     * Kiểm tra khả năng ghép từ (Sử dụng cơ chế Pool để tránh dùng trùng chữ cái).
     */
    private fun canFormWord(word: String, availableChars: List<Char>): Boolean {
        val pool = availableChars.toMutableList()
        for (char in word) {
            if (!pool.remove(char)) {
                return false
            }
        }
        return true
    }
}