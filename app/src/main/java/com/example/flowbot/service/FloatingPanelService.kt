package com.example.flowbot.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.flowbot.ui.MainActivity

data class RegionOfInterest(val bounds: Rect, val label: String) {
    companion object {
        const val LABEL_LETTER_WHEEL = "LETTER_WHEEL"
    }
}

class FloatingPanelService : Service() {

    private lateinit var windowManager: WindowManager
    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var btnToggle: TextView? = null
    private var btnDefineRegions: TextView? = null
    private var tvScannedResult: TextView? = null
    private var tvMinDisplay: TextView? = null

    private var roiWheelView: View? = null
    private var roiWheelParams: WindowManager.LayoutParams? = null
    private var roiDefineMode: Boolean = false

    companion object {
        @Volatile var botEnabled: Boolean = false
        @Volatile var roiWheel: RegionOfInterest? = null

        @Volatile var minWordLen: Int = 3

        var instance: FloatingPanelService? = null
        private const val PREFS_NAME = "flowbot_prefs"
        private const val PREF_ROI_WHEEL = "roi_wheel"
        private const val NOTIF_CHANNEL_ID = "flowbot_fg_channel"
        private const val NOTIF_ID = 1001
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundWithNotification()
        loadSavedRois()
        inflatePanel()
        inflateRoiOverlays()
    }

    private fun startForegroundWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(NOTIF_CHANNEL_ID, "FlowBot Panel", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIF_CHANNEL_ID).setContentTitle("FlowBot").setContentText("Bot active").setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(openIntent).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("FlowBot").setContentText("Bot active").setSmallIcon(android.R.drawable.ic_dialog_info).build()
        }
        startForeground(NOTIF_ID, notification)
    }

    private fun inflatePanel() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.argb(240, 30, 30, 30))
                cornerRadius = 60f
                setStroke(3, Color.parseColor("#444444"))
            }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(30, 15, 30, 15)
        }

        val dragHandle = TextView(this).apply {
            text = "✥"
            textSize = 24f
            setTextColor(Color.GRAY)
            setPadding(0, 0, 20, 0)
        }

        btnToggle = TextView(this).apply {
            text = "▶️"
            textSize = 20f
            setPadding(10, 0, 10, 0)
            setOnClickListener { toggleBot() }
        }

        btnDefineRegions = TextView(this).apply {
            text = "✏️"
            textSize = 20f
            setPadding(10, 0, 10, 0)
            setOnClickListener { toggleRoiMode() }
        }

        val btnMinDown = TextView(this).apply {
            text = "➖"
            textSize = 16f
            setPadding(20, 0, 10, 0)
            setOnClickListener {
                if (minWordLen > 2) {
                    minWordLen--
                    updateMinDisplay()
                }
            }
        }

        tvMinDisplay = TextView(this).apply {
            text = "Min: $minWordLen"
            textSize = 15f
            setTextColor(Color.YELLOW)
            setPadding(10, 0, 10, 0)
        }

        val btnMinUp = TextView(this).apply {
            text = "➕"
            textSize = 16f
            setPadding(10, 0, 20, 0)
            setOnClickListener {
                if (minWordLen < 8) {
                    minWordLen++
                    updateMinDisplay()
                }
            }
        }

        tvScannedResult = TextView(this).apply {
            text = "[ ... ]"
            textSize = 16f
            setTextColor(Color.parseColor("#00FF00"))
            setPadding(10, 0, 0, 0)
            val metrics = resources.displayMetrics
            maxWidth = (150 * metrics.density).toInt()
        }

        panel.addView(dragHandle)
        panel.addView(btnToggle)
        panel.addView(btnDefineRegions)
        panel.addView(btnMinDown)
        panel.addView(tvMinDisplay)
        panel.addView(btnMinUp)
        panel.addView(tvScannedResult)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        panelParams = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 50; y = 250
        }

        var initialX = 0; var initialY = 0; var touchX = 0f; var touchY = 0f
        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { initialX = panelParams!!.x; initialY = panelParams!!.y; touchX = event.rawX; touchY = event.rawY; true }
                MotionEvent.ACTION_MOVE -> { panelParams!!.x = initialX + (event.rawX - touchX).toInt(); panelParams!!.y = initialY + (event.rawY - touchY).toInt(); windowManager.updateViewLayout(panel, panelParams); true }
                else -> false
            }
        }
        panelView = panel
        windowManager.addView(panel, panelParams)
    }

    private fun updateMinDisplay() {
        Handler(Looper.getMainLooper()).post {
            tvMinDisplay?.text = "Min: $minWordLen"
        }
    }

    private fun inflateRoiOverlays() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val wheelRect = roiWheel?.bounds ?: Rect(200, 1000, 800, 1600)

        val box = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(8, Color.parseColor("#00E5FF"))
                setColor(Color.TRANSPARENT)
            }

            // Chữ hướng dẫn ở giữa
            addView(TextView(this@FloatingPanelService).apply {
                text = "REGION 2"
                setTextColor(Color.WHITE)
                textSize = 14f
                gravity = Gravity.CENTER
                setShadowLayer(5f, 2f, 2f, Color.BLACK)
            })

            // 🟢 THÊM MŨI TÊN KÉO DÃN (RESIZE HANDLE) Ở GÓC DƯỚI BÊN PHẢI
            addView(TextView(this@FloatingPanelService).apply {
                text = "↘"
                setTextColor(Color.parseColor("#00E5FF"))
                textSize = 32f
                gravity = Gravity.BOTTOM or Gravity.END
                setPadding(0, 0, 40, 40) // Đẩy mũi tên lùi vào trong một chút để khớp với đường tròn
                setShadowLayer(4f, 2f, 2f, Color.BLACK)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }

        roiWheelParams = WindowManager.LayoutParams(wheelRect.width(), wheelRect.height(), type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = wheelRect.left; y = wheelRect.top
        }

        setupUniversalResize(box, roiWheelParams!!)
        roiWheelView = box
        windowManager.addView(roiWheelView, roiWheelParams)
        roiWheelView?.visibility = View.GONE
    }

    // 🟢 HỆ THỐNG KÉO DÃN HÌNH TRÒN ĐỒNG ĐỀU MỚI
    private fun setupUniversalResize(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0; var initialY = 0; var initialSize = 0; var touchX = 0f; var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialSize = params.width // Width và Height luôn bằng nhau
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()

                    // Nếu chạm vào góc dưới bên phải (Vùng chứa mũi tên ↘)
                    if (event.x > initialSize * 0.6 && event.y > initialSize * 0.6) {
                        // Kéo ra / thu vào đồng đều cả 2 chiều (Lấy trung bình cộng của lực kéo X và Y)
                        val delta = (dx + dy) / 2
                        val newSize = Math.max(300, initialSize + delta) // Tối thiểu 300px để không bị teo nhỏ quá

                        params.width = newSize
                        params.height = newSize
                    } else {
                        // Nếu nắm vào chỗ khác -> Di chuyển toàn bộ hình tròn
                        params.x = initialX + dx
                        params.y = initialY + dy
                    }
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleRoiMode() {
        roiDefineMode = !roiDefineMode
        if (roiDefineMode) {
            btnDefineRegions?.text = "💾"
            roiWheelView?.visibility = View.VISIBLE
        } else {
            btnDefineRegions?.text = "✏️"
            saveRois()
            roiWheelView?.visibility = View.GONE
        }
    }

    private fun toggleBot() {
        botEnabled = !botEnabled
        btnToggle?.text = if (botEnabled) "⏹️" else "▶️"
        if (botEnabled) updateScannedText("")
    }

    private fun saveRois() {
        val wp = roiWheelParams ?: return
        val wheelRect = Rect(wp.x, wp.y, wp.x + wp.width, wp.y + wp.height) // width = height
        roiWheel = RegionOfInterest(wheelRect, RegionOfInterest.LABEL_LETTER_WHEEL)
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(PREF_ROI_WHEEL, wheelRect.flattenToString()).apply()
    }

    private fun loadSavedRois() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(PREF_ROI_WHEEL, null)?.let { s ->
            Rect.unflattenFromString(s)?.let { r ->
                // 🟢 ÉP CHUẨN HÌNH TRÒN: Nếu dữ liệu cũ lưu hình chữ nhật, sẽ tự động bẻ thành hình vuông/tròn
                val size = Math.max(r.width(), r.height())
                roiWheel = RegionOfInterest(Rect(r.left, r.top, r.left + size, r.top + size), RegionOfInterest.LABEL_LETTER_WHEEL)
            }
        }
    }

    fun updateScannedText(text: String) {
        Handler(Looper.getMainLooper()).post {
            tvScannedResult?.text = if (text.isEmpty()) "[ ... ]" else "[ $text ]"
        }
    }

    fun resetPlayButton() {
        Handler(Looper.getMainLooper()).post {
            botEnabled = false
            btnToggle?.text = "▶️"
        }
    }

    override fun onDestroy() {
        instance = null
        try { windowManager.removeView(panelView); windowManager.removeView(roiWheelView) } catch (_: Exception) {}
        super.onDestroy()
    }
}