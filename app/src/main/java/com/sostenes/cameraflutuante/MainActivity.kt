package com.sostenes.cameraflutuante

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var statusOverlay: TextView
    private lateinit var statusCamera: TextView
    private lateinit var statusNotifications: TextView
    private lateinit var hint: TextView
    private lateinit var btnOpen: Button
    private lateinit var btnClose: Button
    private lateinit var statusControlsAuto: TextView
    private lateinit var statusControlsAlways: TextView
    private lateinit var statusControlsHidden: TextView
    private lateinit var prefs: android.content.SharedPreferences

    private val cameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshUi() }

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshUi() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusOverlay = findViewById(R.id.statusOverlay)
        statusCamera = findViewById(R.id.statusCamera)
        statusNotifications = findViewById(R.id.statusNotifications)
        hint = findViewById(R.id.hint)
        btnOpen = findViewById(R.id.btnOpen)
        btnClose = findViewById(R.id.btnClose)
        statusControlsAuto = findViewById(R.id.statusControlsAuto)
        statusControlsAlways = findViewById(R.id.statusControlsAlways)
        statusControlsHidden = findViewById(R.id.statusControlsHidden)
        prefs = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)

        findViewById<android.view.View>(R.id.rowControlsAuto).setOnClickListener {
            setControlsMode(OverlayService.CONTROLS_AUTO)
        }
        findViewById<android.view.View>(R.id.rowControlsAlways).setOnClickListener {
            setControlsMode(OverlayService.CONTROLS_ALWAYS)
        }
        findViewById<android.view.View>(R.id.rowControlsHidden).setOnClickListener {
            setControlsMode(OverlayService.CONTROLS_HIDDEN)
        }

        findViewById<android.view.View>(R.id.rowOverlay).setOnClickListener {
            openOverlaySettings()
        }
        findViewById<android.view.View>(R.id.rowCamera).setOnClickListener {
            requestCamera()
        }
        findViewById<android.view.View>(R.id.rowNotifications).setOnClickListener {
            requestNotifications()
        }

        btnOpen.setOnClickListener { openFloatingCamera() }
        btnClose.setOnClickListener {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
            refreshUi()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val overlayOk = Settings.canDrawOverlays(this)
        val cameraOk = hasCamera()
        val notificationsOk = hasNotifications()

        bindStatus(statusOverlay, overlayOk)
        bindStatus(statusCamera, cameraOk)
        bindStatus(statusNotifications, notificationsOk)

        hint.visibility = android.view.View.GONE
        when {
            !overlayOk -> showHint(getString(R.string.need_overlay))
            !cameraOk -> showHint(getString(R.string.need_camera))
            OverlayService.isRunning -> showHint(getString(R.string.camera_on))
        }

        btnClose.visibility = if (OverlayService.isRunning) android.view.View.VISIBLE else android.view.View.GONE
        bindControlsMode()
    }

    private fun bindControlsMode() {
        val mode = prefs.getString(OverlayService.KEY_CONTROLS, OverlayService.CONTROLS_AUTO)
        bindChoice(statusControlsAuto, mode == OverlayService.CONTROLS_AUTO)
        bindChoice(statusControlsAlways, mode == OverlayService.CONTROLS_ALWAYS)
        bindChoice(statusControlsHidden, mode == OverlayService.CONTROLS_HIDDEN)
    }

    private fun bindChoice(view: TextView, selected: Boolean) {
        view.text = if (selected) getString(R.string.controls_selected) else ""
        view.setTextColor(ContextCompat.getColor(this, R.color.ok))
    }

    private fun setControlsMode(mode: String) {
        prefs.edit().putString(OverlayService.KEY_CONTROLS, mode).apply()
        bindControlsMode()
        if (OverlayService.isRunning) {
            startService(Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_REFRESH))
        }
    }

    private fun bindStatus(view: TextView, ok: Boolean) {
        view.text = getString(if (ok) R.string.status_ok else R.string.status_missing)
        view.setTextColor(ContextCompat.getColor(this, if (ok) R.color.ok else R.color.warn))
    }

    private fun showHint(text: String) {
        hint.text = text
        hint.visibility = android.view.View.VISIBLE
    }

    private fun openFloatingCamera() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return
        }
        if (!hasCamera()) {
            requestCamera()
            return
        }
        if (!hasNotifications()) {
            requestNotifications()
        }
        ContextCompat.startForegroundService(
            this,
            Intent(this, OverlayService::class.java).setAction(OverlayService.ACTION_START),
        )
        moveTaskToBack(true)
    }

    private fun hasCamera(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun hasNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestCamera() {
        cameraPermission.launch(Manifest.permission.CAMERA)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        startActivity(intent)
    }
}
