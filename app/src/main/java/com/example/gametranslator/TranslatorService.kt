package com.example.gametranslator

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.Executors
import kotlin.math.hypot

class TranslatorService : Service() {

    companion object {
        const val ACTION_START = "com.example.gametranslator.START"
        const val ACTION_STOP = "com.example.gametranslator.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "translator"
        private const val NOTI_ID = 1
        private const val AUTO_INTERVAL_MS = 2500L
        private val BLUE = Color.argb(210, 30, 110, 200)
        private val GREEN = Color.argb(210, 30, 160, 80)
    }

    private val main = Handler(Looper.getMainLooper())
    private val bgThread = HandlerThread("gt-capture").apply { start() }
    private val bg = Handler(bgThread.looper)
    private val worker = Executors.newSingleThreadExecutor()
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val cache = HashMap<String, String>() // chỉ dùng trên thread worker

    private lateinit var wm: WindowManager
    private lateinit var overlay: TranslationOverlayView
    private lateinit var overlayLp: WindowManager.LayoutParams
    private lateinit var button: TextView
    private lateinit var buttonLp: WindowManager.LayoutParams
    private var buttonSize = 0

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var sw = 0
    private var sh = 0
    private var dpi = 0

    @Volatile
    private var wantFrame = false
    private var busy = false
    private var auto = false

    private val enableFrame = Runnable { wantFrame = true }
    private val frameTimeout = Runnable {
        if (wantFrame) {
            wantFrame = false
            finishBusy()
        }
    }
    private val autoTick = object : Runnable {
        override fun run() {
            if (!auto) return
            if (!busy) triggerCapture()
            main.postDelayed(this, AUTO_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Luôn gọi startForeground trước (bắt buộc với startForegroundService).
        startAsForeground()
        if (intent == null || action != ACTION_START) {
            if (projection == null) stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        val code = intent.getIntExtra(EXTRA_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val p = mpm.getMediaProjection(code, data)
            projection = p
            // Android 14+: phải đăng ký callback trước khi tạo VirtualDisplay.
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { stopSelf() }
                }
            }, main)
            screenSize()
            setupOverlay()
            setupButton()
            setupCapture(p)
        } catch (e: Exception) {
            toast("Không khởi động được: ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Dịch màn hình", NotificationManager.IMPORTANCE_LOW)
        )
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, TranslatorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("Dịch Game đang chạy")
            .setContentText("Chạm nút nổi để dịch · giữ nút để bật/tắt tự động")
            .addAction(0, "Dừng", stopPi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTI_ID, n)
        }
    }

    // ---------------------------------------------------------------- màn hình

    private fun screenSize() {
        val dm = getSystemService(DisplayManager::class.java)
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(m)
        sw = m.widthPixels
        sh = m.heightPixels
        dpi = m.densityDpi
    }

    private fun newReader(): ImageReader {
        val r = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 2)
        r.setOnImageAvailableListener(object : ImageReader.OnImageAvailableListener {
            override fun onImageAvailable(rd: ImageReader) {
                val img: Image? = try {
                    rd.acquireLatestImage()
                } catch (e: Exception) {
                    null
                }
                if (img == null) return
                if (!wantFrame) {
                    img.close() // luôn "xả" khung hình để luồng không bị nghẽn
                    return
                }
                wantFrame = false
                val bmp = try {
                    toBitmap(img)
                } catch (e: Exception) {
                    null
                } finally {
                    img.close()
                }
                main.removeCallbacks(frameTimeout)
                if (bmp != null) process(bmp) else main.post { finishBusy() }
            }
        }, bg)
        return r
    }

    private fun toBitmap(img: Image): Bitmap {
        val p = img.planes[0]
        val rowPadding = p.rowStride - p.pixelStride * img.width
        val wide = Bitmap.createBitmap(
            img.width + rowPadding / p.pixelStride, img.height, Bitmap.Config.ARGB_8888
        )
        wide.copyPixelsFromBuffer(p.buffer)
        if (rowPadding == 0) return wide
        val cropped = Bitmap.createBitmap(wide, 0, 0, img.width, img.height)
        wide.recycle()
        return cropped
    }

    private fun setupCapture(p: MediaProjection) {
        val r = newReader()
        reader = r
        virtualDisplay = p.createVirtualDisplay(
            "gt-capture", sw, sh, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, bg
        )
    }

    /** Xoay màn hình (dọc <-> ngang): dựng lại ImageReader và cửa sổ overlay. */
    private fun refreshSize(): Boolean {
        val ow = sw
        val oh = sh
        screenSize()
        if (ow == sw && oh == sh) return false
        val old = reader
        val r = newReader()
        reader = r
        virtualDisplay?.resize(sw, sh, dpi)
        virtualDisplay?.surface = r.surface
        old?.close()
        overlay.clear()
        overlayLp.width = sw
        overlayLp.height = sh
        wm.updateViewLayout(overlay, overlayLp)
        return true
    }

    // ---------------------------------------------------------------- overlay

    private fun setupOverlay() {
        wm = getSystemService(WindowManager::class.java)
        overlay = TranslationOverlayView(this)
        overlay.visibility = View.INVISIBLE
        overlayLp = WindowManager.LayoutParams(
            sw, sh,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or // chạm xuyên qua xuống game
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(overlay, overlayLp)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupButton() {
        val d = resources.displayMetrics.density
        buttonSize = (52 * d).toInt()
        button = TextView(this).apply {
            text = "Dịch"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(BLUE)
            }
        }
        buttonLp = WindowManager.LayoutParams(
            buttonSize, buttonSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (8 * d).toInt()
            y = (sh * 0.4f).toInt()
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false
        var longFired = false
        val longRunnable = Runnable {
            longFired = true
            toggleAuto()
        }
        button.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = buttonLp.x
                    startY = buttonLp.y
                    downX = e.rawX
                    downY = e.rawY
                    moved = false
                    longFired = false
                    main.postDelayed(longRunnable, 700)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop) {
                        moved = true
                        main.removeCallbacks(longRunnable)
                    }
                    if (moved) {
                        buttonLp.x = startX + dx.toInt()
                        buttonLp.y = startY + dy.toInt()
                        wm.updateViewLayout(button, buttonLp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longRunnable)
                    if (!moved && !longFired) onTap()
                }
                MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longRunnable)
            }
            true
        }
        wm.addView(button, buttonLp)
    }

    private fun updateButton() {
        button.text = if (busy) "…" else "Dịch"
        (button.background as GradientDrawable).setColor(if (auto) GREEN else BLUE)
    }

    private fun onTap() {
        if (overlay.hasItems() && !auto) {
            overlay.clear()
            overlay.visibility = View.INVISIBLE
        } else {
            triggerCapture()
        }
    }

    private fun toggleAuto() {
        auto = !auto
        main.removeCallbacks(autoTick)
        if (auto) main.post(autoTick)
        updateButton()
        toast(if (auto) "Tự động dịch: BẬT" else "Tự động dịch: TẮT")
    }

    // ---------------------------------------------------------------- pipeline

    private fun triggerCapture() {
        if (busy) return
        busy = true
        updateButton()
        val changed = refreshSize()
        // Ẩn bản dịch cũ để OCR đọc được chữ Hán gốc phía dưới.
        overlay.visibility = View.INVISIBLE
        main.removeCallbacks(frameTimeout)
        main.postDelayed(enableFrame, if (changed) 500L else 180L)
        main.postDelayed(frameTimeout, 3000L)
    }

    private fun finishBusy() {
        busy = false
        updateButton()
    }

    private fun hasHan(s: String) = s.any { it in '\u4E00'..'\u9FFF' || it in '\u3400'..'\u4DBF' }

    private fun process(bmp: Bitmap) {
        // Khung hình đã lấy xong: trả bản dịch cũ lên lại trong lúc chờ kết quả mới.
        main.post { if (overlay.hasItems()) overlay.visibility = View.VISIBLE }
        worker.execute {
            try {
                val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)))
                val btn = Rect(buttonLp.x, buttonLp.y, buttonLp.x + buttonSize, buttonLp.y + buttonSize)
                val items = ArrayList<TranslationOverlayView.Item>()
                for (b in result.textBlocks) {
                    val box = b.boundingBox ?: continue
                    if (Rect.intersects(box, btn)) continue // bỏ qua chính nút nổi
                    val src = b.lines.joinToString("") { it.text }.trim()
                    if (!hasHan(src)) continue
                    val vi = cache[src]
                        ?: Tasks.await(TranslateEngine.translator.translate(src)).also { cache[src] = it }
                    items.add(TranslationOverlayView.Item(box, vi, b.lines.size))
                }
                main.post { showResult(items) }
            } catch (e: Exception) {
                main.post { toast("Lỗi: ${e.message}") }
            } finally {
                bmp.recycle()
                main.post { finishBusy() }
            }
        }
    }

    private fun showResult(items: List<TranslationOverlayView.Item>) {
        overlay.setItems(items)
        overlay.visibility = if (items.isEmpty()) View.INVISIBLE else View.VISIBLE
        if (items.isEmpty() && !auto) toast("Không thấy chữ Hán trên màn hình")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        auto = false
        main.removeCallbacksAndMessages(null)
        runCatching { wm.removeView(button) }
        runCatching { wm.removeView(overlay) }
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        worker.shutdownNow()
        bgThread.quitSafely()
        super.onDestroy()
    }
}
