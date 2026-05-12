package com.example.flowbot.vision

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.example.flowbot.model.*
import com.example.flowbot.service.RegionOfInterest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.math.atan2

interface VisionProvider {
    suspend fun extractBoard(
        rootNode: AccessibilityNodeInfo?, screenshot: Bitmap?,
        roiGrid: RegionOfInterest, roiWheel: RegionOfInterest
    ): BoardState?

    fun extractGridLimits(screenshot: Bitmap, roiGrid: RegionOfInterest): Pair<Int, Int>?
}

class PureMlKitVisionProvider : VisionProvider {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun extractGridLimits(screenshot: Bitmap, roiGrid: RegionOfInterest): Pair<Int, Int>? {
        return null // Đã bỏ dùng Region 1
    }

    override suspend fun extractBoard(
        rootNode: AccessibilityNodeInfo?, screenshot: Bitmap?,
        roiGrid: RegionOfInterest, roiWheel: RegionOfInterest
    ): BoardState? = coroutineScope {
        if (screenshot == null) return@coroutineScope null

        try {
            val safeLeft = Math.max(0, roiWheel.bounds.left)
            val safeTop = Math.max(0, roiWheel.bounds.top)
            val width = Math.min(screenshot.width - safeLeft, roiWheel.bounds.width())
            val height = Math.min(screenshot.height - safeTop, roiWheel.bounds.height())

            val wheelBmp = Bitmap.createBitmap(screenshot, safeLeft, safeTop, width, height)

            val blobs = findTextBlobs(wheelBmp)
            val cx = width / 2.0f
            val cy = height / 2.0f
            val rx = width / 2.0
            val ry = height / 2.0

            val validBlobs = blobs.filter { rect ->
                val dx = rect.exactCenterX() - cx
                val dy = rect.exactCenterY() - cy
                val ellipseValue = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
                ellipseValue > 0.02 && ellipseValue < 1.2
            }

            if (validBlobs.isEmpty()) return@coroutineScope null

            val sortedBlobs = validBlobs.sortedBy { rect ->
                val angleDeg = Math.toDegrees(atan2((rect.exactCenterY() - cy).toDouble(), (rect.exactCenterX() - cx).toDouble()))
                (angleDeg + 450) % 360
            }

            val finalTiles = mutableListOf<LetterTile>()

            val deferredResults = sortedBlobs.map { blob ->
                async {
                    val pad = 20
                    val gap = 50
                    val bWidth = blob.width()
                    val bHeight = blob.height()

                    val cleanBmp = Bitmap.createBitmap(bWidth * 3 + gap * 2 + pad * 2, bHeight + pad * 2, Bitmap.Config.ARGB_8888)
                    cleanBmp.eraseColor(Color.WHITE)

                    var topHalfPixels = 0
                    var bottomHalfPixels = 0
                    val halfHeightY = blob.top + bHeight / 2

                    for (y in blob.top..blob.bottom) {
                        for (x in blob.left..blob.right) {
                            val color = wheelBmp.getPixel(x, y)
                            val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)

                            if ((r * 0.299 + g * 0.587 + b * 0.114).toInt() < 190) {
                                val py = y - blob.top + pad
                                val px = x - blob.left + pad

                                cleanBmp.setPixel(px, py, Color.BLACK)
                                cleanBmp.setPixel(px + bWidth + gap, py, Color.BLACK)
                                cleanBmp.setPixel(px + (bWidth + gap) * 2, py, Color.BLACK)

                                if (y < halfHeightY) topHalfPixels++ else bottomHalfPixels++
                            }
                        }
                    }

                    val image = InputImage.fromBitmap(cleanBmp, 0)
                    val visionText = suspendCoroutine<com.google.mlkit.vision.text.Text> { cont ->
                        recognizer.process(image)
                            .addOnSuccessListener { cont.resume(it) }
                            .addOnFailureListener { cont.resumeWithException(it) }
                    }

                    val rawAiOutput = visionText.text.trim().uppercase()
                    Log.d("FlowBot_Debug", "🔎 Clone x3 -> AI đọc được: [$rawAiOutput]")

                    var correctedText = rawAiOutput
                        .replace("0", "O")
                        .replace("()", "O")
                        .replace("[]", "O")
                        .replace("1", "I")
                        .replace("|", "I")
                        .replace("!", "I")
                        .replace("[", "L")
                        .replace("]", "L")
                        .replace("(", "C")
                        .replace("<", "C")
                        .replace("3", "B")

                    val cleanText = correctedText.filter { it.isLetter() }
                    val aspectRatio = bWidth.toFloat() / bHeight.toFloat()

                    if (cleanText.isNotEmpty()) {
                        var finalChar = cleanText[0]

                        // Cân điện tử cho W/M
                        if (finalChar == 'W' || finalChar == 'M') {
                            finalChar = if (topHalfPixels > bottomHalfPixels) 'W' else 'M'
                        }

                        val globalRect = android.graphics.Rect(
                            safeLeft + blob.left, safeTop + blob.top,
                            safeLeft + blob.right, safeTop + blob.bottom
                        )
                        LetterTile(finalChar, globalRect)
                    } else {
                        // 🛟 PHAO CỨU SINH TỨ TƯỢNG (BẢN UPDATE: CÂN TRÁI/PHẢI)
                        if (aspectRatio < 0.45f) {
                            Log.w("FlowBot_Debug", "🛟 Dáng siêu gầy (ratio=$aspectRatio) -> CHỐT CHỮ [I]")
                            val globalRect = android.graphics.Rect(safeLeft + blob.left, safeTop + blob.top, safeLeft + blob.right, safeTop + blob.bottom)
                            LetterTile('I', globalRect)
                        } else {
                            val pad_analysis = 30
                            val analysisBmp = Bitmap.createBitmap(bWidth + pad_analysis * 2, bHeight + pad_analysis * 2, Bitmap.Config.ARGB_8888)
                            analysisBmp.eraseColor(Color.WHITE)

                            for (y in blob.top..blob.bottom) {
                                for (x in blob.left..blob.right) {
                                    val color = wheelBmp.getPixel(x, y)
                                    val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
                                    if ((r * 0.299 + g * 0.587 + b * 0.114).toInt() < 190) {
                                        analysisBmp.setPixel(x - blob.left + pad_analysis, y - blob.top + pad_analysis, Color.BLACK)
                                    }
                                }
                            }

                            var tl = 0; var tr = 0; var bl = 0; var br = 0
                            val midY = pad_analysis + (bHeight / 2)
                            val midX = pad_analysis + (bWidth / 2)

                            for (y in pad_analysis until pad_analysis + bHeight) {
                                for (x in pad_analysis until pad_analysis + bWidth) {
                                    if (analysisBmp.getPixel(x, y) == Color.BLACK) {
                                        if (y < midY) {
                                            if (x < midX) tl++ else tr++
                                        } else {
                                            if (x < midX) bl++ else br++
                                        }
                                    }
                                }
                            }

                            // 🟢 LOGIC MỚI: TÍNH TỔNG NỬA TRÁI VÀ NỬA PHẢI
                            val leftSum = tl + bl
                            val rightSum = tr + br

                            val finalChar = if (leftSum > rightSum * 1.3f) {
                                // Nửa TRÁI nặng hơn hẳn (Có cột sống bên trái) -> L hoặc E
                                // Nếu góc Trên-Phải có nét gạch ngang -> E, ngược lại -> L
                                if (tr > tl * 0.20f) 'E' else 'L'
                            } else if (rightSum > leftSum * 1.2f) {
                                // Nửa PHẢI nặng hơn -> J
                                'J'
                            } else {
                                // TRÁI PHẢI cân bằng -> Các chữ tròn như O, Q
                                if (br > bl * 1.15f) 'Q' else 'O'
                            }

                            Log.w("FlowBot_Debug", "🛟 Cân Trái/Phải (Trái:$leftSum, Phải:$rightSum) -> CHỐT CHỮ [$finalChar]")

                            val globalRect = android.graphics.Rect(safeLeft + blob.left, safeTop + blob.top, safeLeft + blob.right, safeTop + blob.bottom)
                            LetterTile(finalChar, globalRect)
                        }
                    }
                }
            }

            val results = deferredResults.awaitAll()
            for (tile in results) {
                if (tile != null) finalTiles.add(tile)
            }

            return@coroutineScope BoardState(slots = emptyList(), availableTiles = finalTiles)

        } catch (e: Exception) {
            Log.e("FlowBot_Vision", "❌ Lỗi hệ thống: ${e.message}")
            return@coroutineScope null
        }
    }

    private fun findTextBlobs(bitmap: Bitmap): List<android.graphics.Rect> {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val visited = BooleanArray(width * height)
        val blobs = mutableListOf<android.graphics.Rect>()
        val qX = IntArray(width * height); val qY = IntArray(width * height)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                if (visited[idx]) continue
                val color = pixels[idx]
                val r = (color shr 16) and 0xFF; val g = (color shr 8) and 0xFF; val b = color and 0xFF

                val gray = (r * 0.299 + g * 0.587 + b * 0.114).toInt()

                if (gray < 190) {
                    var minX = x; var maxX = x; var minY = y; var maxY = y; var area = 0
                    var head = 0; var tail = 0
                    qX[tail] = x; qY[tail] = y; tail++; visited[idx] = true

                    while (head < tail) {
                        val cx = qX[head]; val cy = qY[head]; head++
                        area++
                        if (cx < minX) minX = cx; if (cx > maxX) maxX = cx
                        if (cy < minY) minY = cy; if (cy > maxY) maxY = cy

                        val dirs = intArrayOf(-1, 0, 1, 0, 0, -1, 0, 1)
                        for (i in 0 until 4) {
                            val nx = cx + dirs[i * 2]; val ny = cy + dirs[i * 2 + 1]
                            if (nx in 0 until width && ny in 0 until height) {
                                val nIdx = ny * width + nx
                                if (!visited[nIdx]) {
                                    val nc = pixels[nIdx]
                                    val nr = (nc shr 16) and 0xFF; val ng = (nc shr 8) and 0xFF; val nb = nc and 0xFF
                                    val ngray = (nr * 0.299 + ng * 0.587 + nb * 0.114).toInt()

                                    if (ngray < 190) {
                                        visited[nIdx] = true; qX[tail] = nx; qY[tail] = ny; tail++
                                    }
                                }
                            }
                        }
                    }
                    if (area > (width * height * 0.001) && area < (width * height * 0.25)) {
                        blobs.add(android.graphics.Rect(minX, minY, maxX, maxY))
                    }
                } else {
                    visited[idx] = true
                }
            }
        }
        return blobs
    }
}