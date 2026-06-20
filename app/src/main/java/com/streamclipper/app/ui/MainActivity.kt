package com.streamclipper.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.streamclipper.app.R
import com.streamclipper.app.databinding.ActivityMainBinding
import com.streamclipper.app.recording.ScreenRecordService

/**
 * Main activity — landscape-locked stream viewer with CLIP button.
 *
 * Responsibilities:
 * - Manage a list of StreamWebViews in a dynamic grid (1/2/4/6)
 * - Request MediaProjection permission and start ScreenRecordService
 * - Trigger clip export via the service
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val streamUrls = mutableListOf<String>()
    private val streamViews = mutableListOf<StreamWebView>()

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startRecordingService(result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupUI()
        requestNotificationPermission()
    }

    private fun setupUI() {
        binding.btnAddStream.setOnClickListener { showAddStreamDialog() }
        binding.btnClip.setOnClickListener { clipBuffer() }
        binding.btnStartRecording.setOnClickListener { requestScreenCapture() }
        updateGridLayout()
        updateRecordingStatus()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(
                this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100
            )
        }
    }

    // ── Stream Management ──────────────────────────────────────────

    private fun showAddStreamDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_add_stream, null)
        val editUrl = dialogView.findViewById<EditText>(R.id.editStreamUrl)

        AlertDialog.Builder(this, R.style.DarkDialogTheme)
            .setTitle("Add Stream")
            .setView(dialogView)
            .setPositiveButton("Add") { _, _ ->
                val url = editUrl.text.toString().trim()
                if (url.isNotEmpty()) addStream(url)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addStream(url: String) {
        if (streamUrls.size >= 6) {
            Toast.makeText(this, "Max 6 streams for performance", Toast.LENGTH_SHORT).show()
            return
        }
        val processed = processStreamUrl(url)
        streamUrls.add(processed)
        val webView = StreamWebView(this)
        webView.loadStreamUrl(processed)
        streamViews.add(webView)
        updateGridLayout()
    }

    /**
     * Converts standard platform URLs to their embeddable equivalents.
     */
    private fun processStreamUrl(url: String): String = when {
        url.contains("youtube.com/watch") -> {
            val id = url.substringAfter("v=").substringBefore("&")
            "https://www.youtube.com/embed/$id?autoplay=1&mute=0"
        }
        url.contains("youtu.be/") -> {
            val id = url.substringAfter("youtu.be/").substringBefore("?")
            "https://www.youtube.com/embed/$id?autoplay=1&mute=0"
        }
        url.contains("twitch.tv/") -> {
            val ch = url.substringAfterLast("/").substringBefore("?")
            "https://player.twitch.tv/?channel=$ch&parent=localhost"
        }
        else -> url
    }

    fun removeStream(index: Int) {
        if (index in streamUrls.indices) {
            streamViews[index].destroy()
            streamViews.removeAt(index)
            streamUrls.removeAt(index)
            updateGridLayout()
        }
    }

    private fun updateGridLayout() {
        binding.streamGrid.removeAllViews()
        val count = streamViews.size

        if (count == 0) {
            binding.emptyStateText.visibility = View.VISIBLE
            return
        }
        binding.emptyStateText.visibility = View.GONE

        val columns = if (count <= 1) 1 else 2
        val rows = (count + columns - 1) / columns
        binding.streamGrid.columnCount = columns
        binding.streamGrid.rowCount = rows

        for ((i, webView) in streamViews.withIndex()) {
            (webView.parent as? ViewGroup)?.removeView(webView)

            val params = GridLayout.LayoutParams().apply {
                rowSpec = GridLayout.spec(i / columns, 1f)
                columnSpec = GridLayout.spec(i % columns, 1f)
                width = 0; height = 0
                setMargins(2, 2, 2, 2)
            }

            val container = LayoutInflater.from(this)
                .inflate(R.layout.item_stream, null) as FrameLayout
            container.findViewById<FrameLayout>(R.id.webViewContainer).addView(
                webView, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            val idx = i
            container.findViewById<ImageButton>(R.id.btnRemoveStream)
                .setOnClickListener { removeStream(idx) }

            binding.streamGrid.addView(container, params)
        }
    }

    // ── Recording ──────────────────────────────────────────────────

    private fun requestScreenCapture() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun startRecordingService(resultCode: Int, data: Intent) {
        val intent = Intent(this, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_START
            putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenRecordService.EXTRA_RESULT_DATA, data)
        }
        startForegroundService(intent)

        binding.root.postDelayed({
            ScreenRecordService.instance?.let { svc ->
                svc.onClipSaved = { name -> runOnUiThread { showClipSavedDialog(name) } }
                svc.onRecordingStateChanged = { runOnUiThread { updateRecordingStatus() } }
                svc.onError = { msg -> runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() } }
            }
            updateRecordingStatus()
        }, 1000)
    }

    // ── Clip ───────────────────────────────────────────────────────

    private fun clipBuffer() {
        if (ScreenRecordService.instance == null) {
            Toast.makeText(this, "Start recording first", Toast.LENGTH_SHORT).show()
            return
        }
        binding.btnClip.animate().scaleX(0.9f).scaleY(0.9f).setDuration(100)
            .withEndAction { binding.btnClip.animate().scaleX(1f).scaleY(1f).setDuration(100).start() }
            .start()
        Toast.makeText(this, "Exporting clip…", Toast.LENGTH_SHORT).show()
        startService(Intent(this, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_CLIP
        })
    }

    private fun showClipSavedDialog(fileName: String) {
        AlertDialog.Builder(this, R.style.DarkDialogTheme)
            .setTitle("✅ Clip Saved!")
            .setMessage("Saved to Movies/StreamClipper/$fileName")
            .setPositiveButton("Open Folder") { _, _ -> openClipFolder() }
            .setNegativeButton("OK", null)
            .show()
    }

    private fun openClipFolder() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            })
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open media folder", Toast.LENGTH_SHORT).show()
        }
    }

    // ── Status UI ──────────────────────────────────────────────────

    private fun updateRecordingStatus() {
        val svc = ScreenRecordService.instance
        if (svc != null) {
            binding.recordingStatus.text = "● Recording buffer active"
            binding.recordingStatus.setTextColor(getColor(R.color.recording_active))
            binding.btnStartRecording.visibility = View.GONE
            binding.btnClip.isEnabled = true
            binding.btnClip.alpha = 1f
            startBufferInfoLoop()
        } else {
            binding.recordingStatus.text = "○ Recording inactive"
            binding.recordingStatus.setTextColor(getColor(R.color.recording_inactive))
            binding.btnStartRecording.visibility = View.VISIBLE
            binding.btnClip.isEnabled = false
            binding.btnClip.alpha = 0.5f
        }
    }

    private var bufferRunnable: Runnable? = null

    private fun startBufferInfoLoop() {
        bufferRunnable?.let { binding.root.handler?.removeCallbacks(it) }
        bufferRunnable = object : Runnable {
            override fun run() {
                val svc = ScreenRecordService.instance ?: return
                val sec = svc.rollingBuffer.bufferDurationMs / 1000
                binding.bufferInfo.text = "Buffer: ${sec}s / 30s"
                binding.root.handler?.postDelayed(this, 1000)
            }
        }
        binding.root.handler?.post(bufferRunnable!!)
    }

    override fun onDestroy() {
        bufferRunnable?.let { binding.root.handler?.removeCallbacks(it) }
        streamViews.forEach { it.destroy() }
        super.onDestroy()
    }
}
