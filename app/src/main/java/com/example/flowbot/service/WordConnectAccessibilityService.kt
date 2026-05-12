package com.example.flowbot.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.example.flowbot.engine.DictionaryEngine
import com.example.flowbot.model.*
import com.example.flowbot.vision.*
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class WordConnectAccessibilityService : AccessibilityService() {

    private val visionScanner: VisionProvider = PureMlKitVisionProvider()
    private lateinit var dictionaryEngine: DictionaryEngine
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var scanJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        dictionaryEngine = DictionaryEngine(this)
        dictionaryEngine.loadDictionary("words.txt")

        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }

        scanJob = serviceScope.launch {
            while (isActive) {
                if (FloatingPanelService.botEnabled) {
                    FloatingPanelService.instance?.updateScannedText("Đang quét...")
                    captureAndProcess()
                } else {
                    delay(500)
                }
            }
        }
    }

    private suspend fun captureAndProcess() {
        val wheelRoi = FloatingPanelService.roiWheel ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bitmap = suspendCoroutine<Bitmap?> { cont ->
                takeScreenshot(Display.DEFAULT_DISPLAY, applicationContext.mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(res: ScreenshotResult) {
                        val hw = res.hardwareBuffer
                        val bmp = Bitmap.wrapHardwareBuffer(hw, res.colorSpace)
                        cont.resume(bmp?.copy(Bitmap.Config.ARGB_8888, false))
                        hw.close()
                    }
                    override fun onFailure(err: Int) { cont.resume(null) }
                })
            }

            if (bitmap != null) {
                // 1. Quét mâm lấy chữ (Gửi vào 1 cái Dummy Grid vì chúng ta không dùng lưới nữa)
                val dummyGridRoi = RegionOfInterest(Rect(0,0,0,0), "DUMMY")
                val board = visionScanner.extractBoard(null, bitmap, dummyGridRoi, wheelRoi)

                if (board != null && board.availableTiles.isNotEmpty()) {
                    val detected = board.availableTiles.map { it.char }.joinToString(" ")
                    FloatingPanelService.instance?.updateScannedText(detected)

                    // 🟢 2. LẤY MIN TỪ UI, MAX BẰNG ĐÚNG TỔNG SỐ CHỮ MÂM
                    val minLen = FloatingPanelService.minWordLen
                    val maxLen = board.availableTiles.size

                    Log.i("FlowBot_Logic", "🎯 QUÉT MÂM: [$detected] | TÌM TỪ TỪ $minLen ĐẾN $maxLen CHỮ CÁI")

                    // 3. NÃO BỘ: Lọc từ điển
                    val validWords = dictionaryEngine.findAllValidWords(board.availableTiles, minLen, maxLen)

                    if (validWords.isNotEmpty()) {
                        swipeWords(validWords, board.availableTiles)
                    }

                    FloatingPanelService.instance?.updateScannedText("Xong!")
                    FloatingPanelService.instance?.resetPlayButton()
                } else {
                    FloatingPanelService.instance?.updateScannedText("Lỗi quét")
                    delay(2000)
                }
            }
        }
    }

    private suspend fun swipeWords(words: List<String>, tiles: List<LetterTile>) {
        for (word in words) {
            if (!FloatingPanelService.botEnabled) break
            val path = Path()
            val used = mutableListOf<LetterTile>()
            var ok = true

            for (i in word.indices) {
                val tile = tiles.firstOrNull { it.char == word[i] && !used.contains(it) }
                if (tile != null) {
                    used.add(tile)
                    if (i == 0) path.moveTo(tile.bounds.exactCenterX(), tile.bounds.exactCenterY())
                    else path.lineTo(tile.bounds.exactCenterX(), tile.bounds.exactCenterY())
                } else { ok = false; break }
            }

            if (ok) {
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, word.length * 250L))
                    .build()

                suspendCoroutine<Unit> { cont ->
                    dispatchGesture(gesture, object : GestureResultCallback() {
                        override fun onCompleted(d: GestureDescription?) { cont.resume(Unit) }
                        override fun onCancelled(d: GestureDescription?) { cont.resume(Unit) }
                    }, null)
                }
                delay(1500)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { super.onDestroy(); serviceScope.cancel() }
}