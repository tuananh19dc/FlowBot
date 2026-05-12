package com.example.flowbot.gesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import com.example.flowbot.model.*

class GestureDispatcher(private val service: AccessibilityService) {

    fun executeAll(solutions: List<SolvedWord>) {
        if (solutions.isEmpty()) return

        // Hiện tại chỉ test vuốt từ đầu tiên tìm được cho an toàn
        val firstSolution = solutions.first()
        executeSwipe(firstSolution.tiles)
    }

    private fun executeSwipe(tiles: List<LetterTile>) {
        if (tiles.isEmpty()) return

        val path = Path()

        // FIX LỖI ÉP KIỂU: exactCenterX() trả về Float chuẩn cho Path
        val startX = tiles[0].bounds.exactCenterX()
        val startY = tiles[0].bounds.exactCenterY()

        path.moveTo(startX, startY)

        // Nối dây sang các chữ cái tiếp theo
        for (i in 1 until tiles.size) {
            val x = tiles[i].bounds.exactCenterX()
            val y = tiles[i].bounds.exactCenterY()
            path.lineTo(x, y)
        }

        // Tạo hành động vuốt (250ms cho mỗi chữ cái để game kịp nhận)
        val swipeDuration = (tiles.size * 250).toLong()
        val stroke = GestureDescription.StrokeDescription(path, 0, swipeDuration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        // Bắn tín hiệu vuốt ra màn hình
        service.dispatchGesture(gesture, null, null)
    }
}