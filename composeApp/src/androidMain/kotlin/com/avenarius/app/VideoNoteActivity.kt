package com.avenarius.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

/**
 * Round video-message recorder (like Telegram): a circular live preview, tap the red
 * button to start and tap again to send, flip the camera, 60 s limit. The finished
 * clip is copied to the Uri passed in the intent data and returned with RESULT_OK.
 */
class VideoNoteActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var timer: TextView
    private lateinit var recButton: View
    private lateinit var flip: TextView
    private var provider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var front = true
    private var discard = false
    private var file: File? = null
    private var startedAt = 0L
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            val s = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            timer.text = String.format("%d:%02d", s / 60, s % 60)
            if (s >= 60) stopRecording() else handler.postDelayed(this, 250)
        }
    }

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            if (r.values.all { it }) {
                startCamera()
            } else {
                Toast.makeText(this, "Нужен доступ к камере и микрофону", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun circle(color: Int, stroke: Int = 0, radius: Float = -1f) = GradientDrawable().apply {
        if (radius < 0) shape = GradientDrawable.OVAL else cornerRadius = radius
        setColor(color)
        if (stroke > 0) setStroke(stroke, Color.WHITE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val side = (minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 0.84f).toInt()
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
            }
        }
        root.addView(previewView, FrameLayout.LayoutParams(side, side, Gravity.CENTER))
        timer = TextView(this).apply {
            text = "0:00"
            setTextColor(Color.WHITE)
            textSize = 20f
        }
        root.addView(timer, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = dp(150) })
        recButton = View(this).apply {
            background = circle(Color.parseColor("#E53935"), dp(4))
            setOnClickListener { if (recording == null) startRecording() else stopRecording() }
        }
        root.addView(recButton, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = dp(56) })
        flip = glassButton("\u27F2") {
            front = !front
            bind()
        }
        root.addView(flip, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END or Gravity.BOTTOM).apply { rightMargin = dp(32); bottomMargin = dp(66) })
        val close = glassButton("\u2715") { cancel() }
        root.addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.TOP).apply { leftMargin = dp(16); topMargin = dp(40) })
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancel()
        })
        val need = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (need.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) startCamera() else permissions.launch(need)
    }

    private fun glassButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 22f
        gravity = Gravity.CENTER
        background = circle(Color.parseColor("#44FFFFFF"))
        setOnClickListener { onClick() }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            provider = future.get()
            bind()
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bind() {
        val p = provider ?: return
        try {
            p.unbindAll()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)
            val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            p.bindToLifecycle(this, selector, preview, videoCapture!!)
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось открыть камеру", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val capture = videoCapture ?: return
        val f = File(cacheDir, "vn_" + System.currentTimeMillis() + ".mp4")
        file = f
        discard = false
        val prepared = capture.output.prepareRecording(this, FileOutputOptions.Builder(f).build()).withAudioEnabled()
        recording = prepared.start(ContextCompat.getMainExecutor(this)) { e ->
            if (e is VideoRecordEvent.Finalize) onFinalize(e)
        }
        startedAt = System.currentTimeMillis()
        recButton.background = circle(Color.parseColor("#E53935"), dp(4), dp(14).toFloat())
        flip.visibility = View.INVISIBLE
        handler.post(tick)
    }

    private fun stopRecording() {
        handler.removeCallbacks(tick)
        recording?.stop()
    }

    private fun cancel() {
        if (recording != null) {
            discard = true
            stopRecording()
        } else {
            setResult(RESULT_CANCELED)
            finish()
        }
    }

    private fun onFinalize(e: VideoRecordEvent.Finalize) {
        recording = null
        val f = file
        val target = intent.data
        if (discard || e.hasError() || f == null || target == null) {
            f?.delete()
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        Executors.newSingleThreadExecutor().execute {
            val ok = try {
                contentResolver.openOutputStream(target)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null
            } catch (ex: Exception) {
                false
            }
            f.delete()
            runOnUiThread {
                if (ok) setResult(RESULT_OK, Intent().setData(target)) else setResult(RESULT_CANCELED)
                finish()
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }
}
