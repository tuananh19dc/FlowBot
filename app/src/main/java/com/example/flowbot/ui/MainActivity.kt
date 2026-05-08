package com.example.flowbot.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.flowbot.service.FloatingPanelService

// ═══════════════════════════════════════════════════════════════════
//  FILE: ui/MainActivity.kt
//  PURPOSE: Permission checklist + "Launch Panel" button.
//
//  Three permissions required (in order):
//  1. SYSTEM_ALERT_WINDOW  → floating overlay
//  2. AccessibilityService → node dumps + gesture injection
//  3. (optional) READ_EXTERNAL_STORAGE → custom dictionary file
//
//  This Activity is intentionally minimal — all real UI lives in the
//  floating panel.  Once both permissions are granted the user can
//  press "Launch Panel" and close this activity.
// ═══════════════════════════════════════════════════════════════════

class MainActivity : AppCompatActivity() {

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvA11yStatus: TextView
    private lateinit var btnGrantOverlay: Button
    private lateinit var btnGrantA11y: Button
    private lateinit var btnLaunch: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }

        // ── Title ──
        layout.addView(TextView(this).apply {
            text = "FlowBot Setup"
            textSize = 24f
        })

        layout.addView(TextView(this).apply {
            text = "\nGrant the permissions below, then launch the floating panel.\n"
            textSize = 14f
        })

        // ── Permission 1: Overlay ──
        tvOverlayStatus = TextView(this)
        btnGrantOverlay = Button(this).apply {
            text = "Grant Overlay Permission"
            setOnClickListener { requestOverlayPermission() }
        }
        layout.addView(tvOverlayStatus)
        layout.addView(btnGrantOverlay)

        // ── Permission 2: Accessibility ──
        tvA11yStatus = TextView(this)
        btnGrantA11y = Button(this).apply {
            text = "Open Accessibility Settings"
            setOnClickListener { openAccessibilitySettings() }
        }
        layout.addView(tvA11yStatus)
        layout.addView(btnGrantA11y)

        // ── Launch ──
        layout.addView(TextView(this).apply {
            text = "\n"
        })
        btnLaunch = Button(this).apply {
            text = "▶  Launch Floating Panel"
            textSize = 16f
            setOnClickListener { launchPanel() }
        }
        layout.addView(btnLaunch)

        // ── Dictionary info ──
        layout.addView(TextView(this).apply {
            text = "\n📚 Dictionary file:\nPlace your word list at res/raw/dictionary.txt\n" +
                   "Format: one word per line, plain text, UTF-8.\n" +
                   "Recommended: ~170k-word English SOWPODS list."
            textSize = 12f
        })

        scroll.addView(layout)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
    }

    // ─── Permission checks ────────────────────────────────────────

    private fun updatePermissionStatus() {
        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (overlayOk) "✅ Overlay: Granted" else "❌ Overlay: Not granted"
        btnGrantOverlay.isEnabled = !overlayOk

        val a11yOk = isAccessibilityServiceEnabled()
        tvA11yStatus.text = if (a11yOk) "✅ Accessibility: Enabled" else "❌ Accessibility: Not enabled"
        btnGrantA11y.isEnabled = !a11yOk

        btnLaunch.isEnabled = overlayOk
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        )
        for (service in enabledServices) {
            val info = service.resolveInfo.serviceInfo
            // So sánh chính xác tên gói và tên class đầy đủ (không viết tắt)
            if (info.packageName == packageName &&
                info.name == "com.example.flowbot.service.WordConnectAccessibilityService") {
                return true
            }
        }
        return false
    }
    
    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun launchPanel() {
        val intent = Intent(this, FloatingPanelService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        // Move app to background so the panel is visible
        moveTaskToBack(true)
    }
}
