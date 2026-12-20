package com.sostenes.cameraflutuante

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Outline
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class OverlayService : LifecycleService() {
    private lateinit var windowManager: WindowManager
    private lateinit var overlay: View
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var previewView: PreviewView
    private lateinit var controls: View
    private lateinit var resizeHandle: View
    private lateinit var prefs: android.content.SharedPreferences

    private var cameraProvider: ProcessCameraProvider? = null
    private var lensFacing = CameraSelector.LENS_FACING_FRONT
    private var overlayAttached = false
    private var chromeVisible = true
    private var lastTapAt = 0L

    private val ui = Handler(Looper.getMainLooper())
    private val hideChrome = Runnable {
        if (chromeMode() == CONTROLS_AUTO) {
            chromeVisible = false
            applyChrome()
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        lensFacing = prefs.getInt(KEY_LENS, CameraSelector.LENS_FACING_FRONT)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        startAsForeground()
        if (!overlayAttached) {
            showOverlay()
        } else if (intent?.action == ACTION_REFRESH) {
            revealChrome()
        }
        isRunning = true
        return START_STICKY
    }

    override fun onDestroy() {
        ui.removeCallbacks(hideChrome)
        cameraProvider?.unbindAll()
        if (overlayAttached) {
            windowManager.removeView(overlay)
            overlayAttached = false
        }
        isRunning = false
        super.onDestroy()
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun showOverlay() {
        overlay = LayoutInflater.from(this).inflate(R.layout.overlay_camera, null)
        previewView = overlay.findViewById(R.id.preview)
        controls = overlay.findViewById(R.id.controls)
        resizeHandle = overlay.findViewById(R.id.resizeHandle)
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER
        previewView.isClickable = false
        previewView.isFocusable = false

        val radius = 18f * resources.displayMetrics.density
        overlay.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        overlay.clipToOutline = true

        val metrics = resources.displayMetrics
        val defaultWidth = (180 * metrics.density).roundToInt()
        val width = prefs.getInt(KEY_WIDTH, defaultWidth)
        val height = heightFor(width)

        params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(KEY_X, (16 * metrics.density).roundToInt())
            y = prefs.getInt(KEY_Y, (96 * metrics.density).roundToInt())
        }
        clampToScreen()

        overlay.findViewById<View>(R.id.btnSwitch).setOnClickListener {
            switchCamera()
            revealChrome()
        }
        overlay.findViewById<View>(R.id.btnClose).setOnClickListener {
            stopSelf()
        }

        bindGestures()
        windowManager.addView(overlay, params)
        overlayAttached = true
        revealChrome()
        previewView.post { startCamera() }
    }

    private fun chromeMode(): String {
        return prefs.getString(KEY_CONTROLS, CONTROLS_AUTO) ?: CONTROLS_AUTO
    }

    private fun applyChrome() {
        val showButtons = when (chromeMode()) {
            CONTROLS_ALWAYS -> true
            CONTROLS_HIDDEN -> false
            else -> chromeVisible
        }
        val showHandle = when (chromeMode()) {
            CONTROLS_ALWAYS -> true
            CONTROLS_HIDDEN -> false
            else -> chromeVisible
        }
        controls.visibility = if (showButtons) View.VISIBLE else View.GONE
        resizeHandle.visibility = if (showHandle) View.VISIBLE else View.GONE
    }

    private fun revealChrome() {
        chromeVisible = true
        applyChrome()
        ui.removeCallbacks(hideChrome)
        if (chromeMode() == CONTROLS_AUTO) {
            ui.postDelayed(hideChrome, 2000)
        }
    }

    private fun keepChromeWhileResizing() {
        if (chromeMode() == CONTROLS_HIDDEN) return
        chromeVisible = true
        applyChrome()
        ui.removeCallbacks(hideChrome)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindGestures() {
        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    keepChromeWhileResizing()
                    val newWidth = (params.width * detector.scaleFactor).roundToInt()
                    applySize(newWidth, keepCenter = true)
                    return true
                }
            },
        )

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false
        var resizing = false
        var startWidth = 0
        val handleSlop = 56f * resources.displayMetrics.density

        fun inResizeCorner(rawX: Float, rawY: Float): Boolean {
            val right = params.x + params.width
            val bottom = params.y + params.height
            return rawX >= right - handleSlop && rawY >= bottom - handleSlop
        }

        overlay.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    startWidth = params.width
                    dragging = false
                    resizing = inResizeCorner(event.rawX, event.rawY)
                    if (resizing) keepChromeWhileResizing()
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    dragging = false
                    resizing = false
                    keepChromeWhileResizing()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount > 1) {
                        true
                    } else if (resizing) {
                        keepChromeWhileResizing()
                        val delta = max(event.rawX - touchX, event.rawY - touchY)
                        applySize((startWidth + delta).roundToInt(), keepCenter = false)
                        true
                    } else {
                        val dx = event.rawX - touchX
                        val dy = event.rawY - touchY
                        if (!dragging && (dx * dx + dy * dy) > 16) dragging = true
                        if (dragging) {
                            params.x = startX + dx.roundToInt()
                            params.y = startY + dy.roundToInt()
                            clampToScreen()
                            windowManager.updateViewLayout(overlay, params)
                        }
                        true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val tapped = !dragging && !resizing && event.actionMasked == MotionEvent.ACTION_UP
                    resizing = false
                    persistLayout()
                    if (tapped) onOverlayTap()
                    else revealChrome()
                    true
                }
                else -> false
            }
        }
    }

    private fun applySize(requestedWidth: Int, keepCenter: Boolean) {
        val metrics = resources.displayMetrics
        val minWidth = (120 * metrics.density).roundToInt()
        val maxWidth = (metrics.widthPixels * 0.92f).roundToInt()
        val newWidth = requestedWidth.coerceIn(minWidth, maxWidth)
        val newHeight = heightFor(newWidth)
        if (keepCenter) {
            params.x += (params.width - newWidth) / 2
            params.y += (params.height - newHeight) / 2
        }
        params.width = newWidth
        params.height = newHeight
        clampToScreen()
        if (overlayAttached) {
            windowManager.updateViewLayout(overlay, params)
        }
    }

    private fun heightFor(width: Int): Int = (width * 4f / 3f).roundToInt()

    private fun clampToScreen() {
        val metrics = resources.displayMetrics
        val maxX = max(0, metrics.widthPixels - params.width)
        val maxY = max(0, metrics.heightPixels - params.height)
        params.x = params.x.coerceIn(0, maxX)
        params.y = params.y.coerceIn(0, maxY)
    }

    private fun persistLayout() {
        prefs.edit()
            .putInt(KEY_X, params.x)
            .putInt(KEY_Y, params.y)
            .putInt(KEY_WIDTH, params.width)
            .putInt(KEY_LENS, lensFacing)
            .apply()
    }

    private fun onOverlayTap() {
        val now = SystemClock.uptimeMillis()
        val doubleTap = now - lastTapAt <= 280
        lastTapAt = now
        if (chromeMode() == CONTROLS_HIDDEN) {
            if (doubleTap) switchCamera()
            return
        }
        if (doubleTap) {
            switchCamera()
            revealChrome()
            return
        }
        if (chromeMode() == CONTROLS_AUTO && !chromeVisible) {
            revealChrome()
        } else {
            revealChrome()
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener(
            {
                try {
                    cameraProvider = future.get()
                    bindCamera()
                } catch (_: Exception) {
                    Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show()
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    private fun switchCamera() {
        val next = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.LENS_FACING_BACK
        } else {
            CameraSelector.LENS_FACING_FRONT
        }
        val provider = cameraProvider
        if (provider != null && !provider.hasCamera(selectorFor(next))) {
            Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show()
            return
        }
        lensFacing = next
        persistLayout()
        bindCamera()
    }

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        val selector = selectorFor(lensFacing)
        if (!provider.hasCamera(selector)) {
            val fallback = if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                CameraSelector.LENS_FACING_BACK
            } else {
                CameraSelector.LENS_FACING_FRONT
            }
            if (!provider.hasCamera(selectorFor(fallback))) {
                Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show()
                return
            }
            lensFacing = fallback
        }

        val preview = Preview.Builder().build().also {
            it.surfaceProvider = previewView.surfaceProvider
        }
        try {
            provider.unbindAll()
            provider.bindToLifecycle(this, selectorFor(lensFacing), preview)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun selectorFor(facing: Int): CameraSelector {
        return CameraSelector.Builder().requireLensFacing(facing).build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.app_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.notification_stop), stop)
            .build()
    }

    companion object {
        const val ACTION_START = "com.sostenes.cameraflutuante.START"
        const val ACTION_STOP = "com.sostenes.cameraflutuante.STOP"
        const val ACTION_REFRESH = "com.sostenes.cameraflutuante.REFRESH"
        const val ACTION_APP_VISIBLE = "com.sostenes.cameraflutuante.APP_VISIBLE"
        const val ACTION_APP_HIDDEN = "com.sostenes.cameraflutuante.APP_HIDDEN"
        const val PREFS = "overlay"
        const val KEY_CONTROLS = "controls"
        const val CONTROLS_AUTO = "auto"
        const val CONTROLS_ALWAYS = "always"
        const val CONTROLS_HIDDEN = "hidden"
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "floating_camera"
        private const val NOTIFICATION_ID = 41
        private const val KEY_X = "x"
        private const val KEY_Y = "y"
        private const val KEY_WIDTH = "width"
        private const val KEY_LENS = "lens"
    }
}
