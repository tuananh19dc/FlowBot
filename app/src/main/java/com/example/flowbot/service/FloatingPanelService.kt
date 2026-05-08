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
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import com.example.flowbot.ui.MainActivity

enum class BotState { IDLE, RUNNING, ERROR }
data class RegionOfInterest(val bounds: Rect, val label: String) {
    companion object {
        const val LABEL_BLANK_GRID = "BLANK_GRID"
        const val LABEL_LETTER_WHEEL = "LETTER_WHEEL"
    }
}

class FloatingPanelService : Service() {

    private lateinit var windowManager: WindowManager

    private var panelView: View? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var tvStatus: TextView? = null
    private var tvStats: TextView? = null
    private var btnToggle: Button? = null
    private var btnDefineRegions: Button? = null

    private var roiGridView: View? = null
    private var roiWheelView: View? = null
    private var roiGridParams: WindowManager.LayoutParams? = null
    private var roiWheelParams: WindowManager.LayoutParams? = null
    private var roiDefineMode: Boolean = false

    companion object {
        @Volatile var botEnabled: Boolean = false
        @Volatile var roiGrid: RegionOfInterest? = null
        @Volatile var roiWheel: RegionOfInterest? = null

        const val ACTION_UPDATE_STATE = "com.example.flowbot.ACTION_UPDATE_STATE"
        const val EXTRA_BOT_STATE = "bot_state"
        const val EXTRA_STATS = "stats"
        private const val PREFS_NAME = "flowbot_prefs"
        private const val PREF_ROI_GRID = "roi_grid"
        private const val PREF_ROI_WHEEL = "roi_wheel"
        private const val NOTIF_CHANNEL_ID = "flowbot_fg_channel"
        private const val NOTIF_ID = 1001
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundWithNotification()
        loadSavedRois()
        inflatePanel()
        inflateRoiOverlays()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE_STATE -> {
                val stateOrdinal = intent.getIntExtra(EXTRA_BOT_STATE, BotState.IDLE.ordinal)
                val stats = intent.getStringExtra(EXTRA_STATS) ?: ""
                updatePanelUi(BotState.values()[stateOrdinal], stats)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        safeRemoveView(panelView)
        safeRemoveView(roiGridView)
        safeRemoveView(roiWheelView)
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIF_CHANNEL_ID,
                "FlowBot Panel",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "FlowBot floating control panel" }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIF_CHANNEL_ID)
                .setContentTitle("FlowBot")
                .setContentText("Bot panel active")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(openIntent)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("FlowBot")
                .setContentText("Bot panel active")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        }

        startForeground(NOTIF_ID, notification)
    }

    private fun inflatePanel() {
        val panel = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(240, 40, 40, 40))
            setPadding(30, 30, 30, 30)
        }

        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
        }

        tvStatus = TextView(this).apply {
            text = "FlowBot • IDLE"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0,0,0,10)
        }

        tvStats = TextView(this).apply {
            text = "Words: 0 / 0"
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0,0,0,20)
        }

        btnToggle = Button(this).apply {
            text = "START"
            setOnClickListener { toggleBot() }
        }

        btnDefineRegions = Button(this).apply {
            text = "SAVE ROI"
            setOnClickListener { toggleRoiMode() }
        }

        container.addView(tvStatus)
        container.addView(tvStats)
        container.addView(btnToggle)
        container.addView(btnDefineRegions)
        panel.addView(container)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 20; y = 200
        }

        var initialX = 0; var initialY = 0
        var touchX = 0f; var touchY = 0f

        panel.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams!!.x; initialY = panelParams!!.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams!!.x = initialX + (touchX - event.rawX).toInt()
                    panelParams!!.y = initialY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(panel, panelParams)
                    true
                }
                else -> false
            }
        }

        panelView = panel
        windowManager.addView(panel, panelParams)
    }

    private fun inflateRoiOverlays() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        fun makeRoiView(color: Int, label: String): Pair<View, WindowManager.LayoutParams> {
            val view = FrameLayout(this).apply {
                setBackgroundColor(color)
            }
            // Thêm hướng dẫn vào Text
            val tv = TextView(this).apply {
                text = "$label\n⇲ Kéo góc dưới phải để dãn"
                setTextColor(Color.WHITE)
                textSize = 14f
                gravity = Gravity.CENTER
            }
            (view as FrameLayout).addView(tv, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ))

            val params = WindowManager.LayoutParams(
                500, 400,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }

            return Pair(view, params)
        }

        val (gridView, gridParams) = makeRoiView(Color.argb(120, 0, 200, 100), "REGION 1 (Lưới chữ)")
        val (wheelView, wheelParams) = makeRoiView(Color.argb(120, 0, 100, 200), "REGION 2 (Mâm nối)")

        gridParams.y  = 300;  gridParams.x  = 100
        wheelParams.y = 1000; wheelParams.x = 100

        roiGridView = gridView;   roiGridParams = gridParams
        roiWheelView = wheelView; roiWheelParams = wheelParams

        // Nạp logic kéo dãn
        setupRoiInteraction(gridView, gridParams)
        setupRoiInteraction(wheelView, wheelParams)

        // Bật sẵn chế độ Define ROI khi mới cài app
        roiDefineMode = true
        gridView.visibility = View.VISIBLE
        wheelView.visibility = View.VISIBLE

        windowManager.addView(gridView,  gridParams)
        windowManager.addView(wheelView, wheelParams)
    }

    // NÂNG CẤP: Logic nhận diện Kéo dãn (Resize) vs Di chuyển (Move)
    private fun setupRoiInteraction(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0; var initialY = 0
        var initialW = 0; var initialH = 0
        var touchX = 0f; var touchY = 0f
        var isResizing = false
        val resizeTolerance = 150 // Điểm mù ở góc phải dưới (pixel) để kích hoạt Resize

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialW = params.width
                    initialH = params.height
                    touchX = event.rawX
                    touchY = event.rawY

                    // Tính toán xem ngón tay có đang chạm vào góc phải dưới không
                    val rect = Rect()
                    v.getGlobalVisibleRect(rect)
                    val touchXInView = event.rawX - rect.left
                    val touchYInView = event.rawY - rect.top

                    isResizing = (touchXInView >= rect.width() - resizeTolerance) &&
                            (touchYInView >= rect.height() - resizeTolerance)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()

                    if (isResizing) {
                        // NẾU LÀ RESIZE: Thay đổi Chiều rộng / Cao
                        params.width = (initialW + dx).coerceAtLeast(200) // Khung tối thiểu 200px
                        params.height = (initialH + dy).coerceAtLeast(200)
                    } else {
                        // NẾU LÀ MOVE: Thay đổi toạ độ X / Y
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
        val vis = if (roiDefineMode) View.VISIBLE else View.GONE
        roiGridView?.visibility = vis
        roiWheelView?.visibility = vis
        btnDefineRegions?.text = if (roiDefineMode) "SAVE ROI" else "EDIT ROI"

        if (!roiDefineMode) {
            saveRois()
        }
    }

    private fun toggleBot() {
        botEnabled = !botEnabled
        btnToggle?.text = if (botEnabled) "STOP" else "START"
        tvStatus?.text = if (botEnabled) "FlowBot • RUNNING" else "FlowBot • IDLE"

        // NÂNG CẤP: Ghi Logcat toạ độ khung khi bấm START
        if (botEnabled) {
            saveRois() // Ép lưu lại toạ độ mới nhất trước khi quét
            Log.i("FlowBot_Setup", "========================================")
            Log.i("FlowBot_Setup", "🚀 LỆNH START ĐÃ KÍCH HOẠT!")
            Log.i("FlowBot_Setup", "📍 Tọa độ vùng Lưới chữ (Region 1): L=${roiGrid?.bounds?.left}, T=${roiGrid?.bounds?.top}, R=${roiGrid?.bounds?.right}, B=${roiGrid?.bounds?.bottom}")
            Log.i("FlowBot_Setup", "📍 Tọa độ vùng Mâm nối (Region 2): L=${roiWheel?.bounds?.left}, T=${roiWheel?.bounds?.top}, R=${roiWheel?.bounds?.right}, B=${roiWheel?.bounds?.bottom}")
            Log.i("FlowBot_Setup", "Đang chờ Module Vision quét màn hình...")
            Log.i("FlowBot_Setup", "========================================")
        }
    }

    private fun saveRois() {
        val gp = roiGridParams ?: return
        val wp = roiWheelParams ?: return

        val gridRect  = Rect(gp.x,  gp.y,  gp.x  + gp.width,  gp.y  + gp.height)
        val wheelRect = Rect(wp.x,  wp.y,  wp.x  + wp.width,  wp.y  + wp.height)

        roiGrid  = RegionOfInterest(gridRect,  RegionOfInterest.LABEL_BLANK_GRID)
        roiWheel = RegionOfInterest(wheelRect, RegionOfInterest.LABEL_LETTER_WHEEL)

        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putString(PREF_ROI_GRID,  gridRect.flattenToString())
            putString(PREF_ROI_WHEEL, wheelRect.flattenToString())
            apply()
        }
    }

    private fun loadSavedRois() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(PREF_ROI_GRID, null)?.let { s ->
            val rect = Rect.unflattenFromString(s)
            if (rect != null) roiGrid = RegionOfInterest(rect, RegionOfInterest.LABEL_BLANK_GRID)
        }
        prefs.getString(PREF_ROI_WHEEL, null)?.let { s ->
            val rect = Rect.unflattenFromString(s)
            if (rect != null) roiWheel = RegionOfInterest(rect, RegionOfInterest.LABEL_LETTER_WHEEL)
        }
    }

    fun updatePanelUi(state: BotState, stats: String) {
        tvStatus?.text = "FlowBot • ${state.name}"
        tvStats?.text = stats
    }

    private fun safeRemoveView(v: View?) {
        try { if (v != null) windowManager.removeView(v) } catch (_: Exception) {}
    }
}