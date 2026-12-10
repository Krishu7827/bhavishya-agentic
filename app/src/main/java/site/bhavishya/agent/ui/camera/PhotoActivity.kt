// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import site.bhavishya.agent.R
import site.bhavishya.agent.ui.momo.MomoLocale
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Q171: Bhavishya takes the photo itself (CameraX) instead of driving the phone's camera app by taps.
 * The lens is chosen by the caller, so "the camera did not switch lens" (session log) can't happen;
 * a short preview with a 3-2-1 countdown, then the shot is saved and handed back to the tool. No AI rounds.
 */
class PhotoActivity : ComponentActivity() {

    private lateinit var preview: PreviewView
    private lateinit var count: TextView
    private lateinit var label: TextView
    private val main = Handler(Looper.getMainLooper())
    private var capture: ImageCapture? = null
    private var done = false

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startCamera() else finishWith(null, "camera permission was not given")
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(MomoLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        window.decorView.setBackgroundColor(Color.BLACK)
        val root = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        count = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 96f)
            paint.isFakeBoldText = true
            setShadowLayer(dp(10f), 0f, 0f, 0x99000000.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(count, FrameLayout.LayoutParams(-1, -1))
        label = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(16f).toInt(), dp(8f).toInt(), dp(16f).toInt(), dp(8f).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(20f); setColor(0x99000000.toInt()); setStroke(dp(1.2f).toInt(), 0xA6FF8A1F.toInt())
            }
            text = getString(R.string.photo_getting_ready)
        }
        root.addView(label, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(56f).toInt() })
        val cancel = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(24f).toInt(), dp(12f).toInt(), dp(24f).toInt(), dp(12f).toInt())
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(24f); setColor(0x66000000) }
            text = getString(R.string.photo_cancel)
            setOnClickListener { finishWith(null, "cancelled by the user") }
        }
        root.addView(cancel, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(48f).toInt() })
        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else askCamera.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera() {
        val front = intent.getBooleanExtra(EXTRA_FRONT, false)
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = runCatching { future.get() }.getOrElse { finishWith(null, "camera not available"); return@addListener }
            val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            if (!runCatching { provider.hasCamera(selector) }.getOrDefault(false)) {
                finishWith(null, "this phone has no ${if (front) "front" else "back"} camera"); return@addListener
            }
            val p = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val shot = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, p, shot)
            }.onFailure { finishWith(null, "camera could not start: ${it.message}"); return@addListener }
            capture = shot
            label.text = getString(if (front) R.string.photo_front else R.string.photo_back)
            countdown(COUNT_FROM)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun countdown(n: Int) {
        if (done) return
        if (n == 0) { count.text = ""; shoot(); return }
        count.text = n.toString()
        count.alpha = 0f; count.scaleX = 1.4f; count.scaleY = 1.4f
        count.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
        main.postDelayed({ countdown(n - 1) }, 1_000)
    }

    private fun shoot() {
        val shot = capture ?: return finishWith(null, "camera not ready")
        val dir = File(filesDir, "camera").apply { mkdirs() }
        val file = File(dir, "IMG_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())}.jpg")
        flash()
        shot.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    label.text = getString(R.string.photo_taken)
                    main.postDelayed({ finishWith(file.absolutePath, null) }, 350)
                }

                override fun onError(e: ImageCaptureException) {
                    finishWith(null, "the photo could not be saved: ${e.message}")
                }
            })
    }

    private fun flash() {
        val white = View(this).apply { setBackgroundColor(Color.WHITE); alpha = 0.9f }
        (window.decorView as? FrameLayout)?.addView(white, FrameLayout.LayoutParams(-1, -1))
        white.animate().alpha(0f).setDuration(260).withEndAction { (white.parent as? FrameLayout)?.removeView(white) }.start()
    }

    private fun finishWith(path: String?, error: String?) {
        if (done) return
        done = true
        XLog.i(TAG, "photo: path=$path error=$error")
        if (path != null) site.bhavishya.agent.ui.momo.MomoEvents.emit(site.bhavishya.agent.ui.momo.MomoEvent.PhotoTaken)
        pending?.let { it.path = path; it.error = error; it.latch.countDown() }
        pending = null
        finish()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (!done) { pending?.let { it.error = "the camera screen was closed"; it.latch.countDown() }; pending = null }
        super.onDestroy()
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private class Request { val latch = CountDownLatch(1); @Volatile var path: String? = null; @Volatile var error: String? = null }

    class Result(val path: String?, val error: String?)

    companion object {
        private const val TAG = "PhotoActivity"
        private const val EXTRA_FRONT = "front"
        private const val COUNT_FROM = 3
        private const val TIMEOUT_S = 60L
        @Volatile private var pending: Request? = null

        /** Blocking (call off the main thread): opens the camera screen, counts down, shoots, returns the file. */
        fun capture(start: (Intent) -> Unit, context: Context, front: Boolean): Result {
            val req = Request()
            pending?.latch?.countDown()
            pending = req
            start(Intent(context, PhotoActivity::class.java).putExtra(EXTRA_FRONT, front).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (!req.latch.await(TIMEOUT_S, TimeUnit.SECONDS)) return Result(null, "the camera did not answer in time")
            return Result(req.path, req.error)
        }
    }
}
