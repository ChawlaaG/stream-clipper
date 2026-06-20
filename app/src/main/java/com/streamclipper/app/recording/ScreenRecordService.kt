package com.streamclipper.app.recording

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import com.streamclipper.app.StreamClipperApp
import kotlinx.coroutines.*
import java.nio.ByteBuffer

/**
 * Foreground service that drives the MediaProjection screen capture.
 *
 * Flow:
 * 1. Activity obtains MediaProjection permission result
 * 2. Activity starts this service with ACTION_START + result extras
 * 3. Service calls startForeground() FIRST (required before getMediaProjection on API 34+)
 * 4. Creates VirtualDisplay -> Surface from MediaCodec encoder
 * 5. Continuously drains encoded H.264 frames into the RollingBuffer
 * 6. On ACTION_CLIP, snapshots the buffer and exports via ClipExporter
 */
class ScreenRecordService : Service() {

    companion object {
        const val TAG = "ScreenRecordService"
        const val ACTION_START = "com.streamclipper.ACTION_START"
        const val ACTION_STOP = "com.streamclipper.ACTION_STOP"
        const val ACTION_CLIP = "com.streamclipper.ACTION_CLIP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        var instance: ScreenRecordService? = null
            private set
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaCodec: MediaCodec? = null
    private var inputSurface: Surface? = null

    val rollingBuffer = RollingBuffer()

    private var isRecording = false
    private var encoderJob: Job? = null
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    var onClipSaved: ((String) -> Unit)? = null
    var onRecordingStateChanged: ((Boolean) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    var screenWidth = 1920
    var screenHeight = 1080
    var screenDensity = 1

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
                @Suppress("DEPRECATION")
                val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (resultData != null) {
                    startForegroundNotification()
                    startRecording(resultCode, resultData)
                }
            }
            ACTION_STOP -> {
                stopRecording()
                stopSelf()
            }
            ACTION_CLIP -> {
                serviceScope.launch { exportClip() }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val notification = Notification.Builder(this, StreamClipperApp.CHANNEL_ID)
            .setContentTitle("StreamClipper")
            .setContentText("Recording buffer active")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        startForeground(1, notification)
    }

    private fun startRecording(resultCode: Int, data: Intent) {
        try {
            val projMgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = projMgr.getMediaProjection(resultCode, data)

            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
            screenDensity = metrics.densityDpi

            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, screenWidth, screenHeight
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
            }

            mediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = createInputSurface()
                start()
            }

            virtualDisplay = mediaProjection?.createVirtualDisplay(
                "StreamClipper", screenWidth, screenHeight, screenDensity,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface, null, null
            )

            isRecording = true
            onRecordingStateChanged?.invoke(true)
            startEncoderDrain()

            mediaProjection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopRecording() }
            }, null)

            Log.d(TAG, "Recording started: ${screenWidth}x${screenHeight}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording", e)
            onError?.invoke("Failed to start recording: ${e.message}")
            stopSelf()
        }
    }

    private fun startEncoderDrain() {
        encoderJob = serviceScope.launch {
            val bufferInfo = MediaCodec.BufferInfo()
            while (isActive && isRecording) {
                val codec = mediaCodec ?: break
                try {
                    val idx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                    if (idx >= 0) {
                        val buf = codec.getOutputBuffer(idx)
                        if (buf != null && bufferInfo.size > 0) {
                            val data = ByteArray(bufferInfo.size)
                            buf.get(data)
                            rollingBuffer.addFrame(
                                EncodedFrame(data, bufferInfo.presentationTimeUs, bufferInfo.flags, bufferInfo.size)
                            )
                        }
                        codec.releaseOutputBuffer(idx, false)
                    }
                } catch (_: IllegalStateException) { break }
            }
        }
    }

    private fun stopRecording() {
        isRecording = false
        encoderJob?.cancel()
        runCatching { mediaCodec?.stop(); mediaCodec?.release() }
        runCatching { virtualDisplay?.release() }
        runCatching { mediaProjection?.stop() }
        mediaCodec = null; virtualDisplay = null; mediaProjection = null; inputSurface = null
        onRecordingStateChanged?.invoke(false)
        Log.d(TAG, "Recording stopped")
    }

    private suspend fun exportClip() {
        try {
            val (configFrames, dataFrames) = rollingBuffer.snapshot()
            if (dataFrames.isEmpty()) {
                withContext(Dispatchers.Main) { onError?.invoke("No buffered frames to export") }
                return
            }
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, screenWidth, screenHeight
            )
            configFrames.forEachIndexed { i, frame ->
                format.setByteBuffer("csd-$i", ByteBuffer.wrap(frame.data))
            }
            val exporter = ClipExporter(this@ScreenRecordService)
            val result = exporter.export(format, dataFrames)
            withContext(Dispatchers.Main) {
                if (result != null) onClipSaved?.invoke(result)
                else onError?.invoke("Failed to export clip")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Export failed", e)
            withContext(Dispatchers.Main) { onError?.invoke("Export failed: ${e.message}") }
        }
    }

    override fun onDestroy() {
        stopRecording()
        rollingBuffer.clear()
        serviceScope.cancel()
        instance = null
        super.onDestroy()
    }
}
