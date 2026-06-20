package com.streamclipper.app.recording

import android.content.ContentValues
import android.content.Context
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.*

/**
 * Exports a snapshot of the rolling buffer to an MP4 file via MediaStore.
 *
 * Uses MediaMuxer to write pre-encoded H.264 NAL units directly—no
 * re-encoding or transcoding is needed, making export nearly instant.
 *
 * Output: Movies/StreamClipper/clip_YYYYMMDD_HHMMSS.mp4
 */
class ClipExporter(private val context: Context) {

    companion object {
        const val TAG = "ClipExporter"
    }

    fun export(format: MediaFormat, frames: List<EncodedFrame>): String? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "clip_$timestamp.mp4"
        return try {
            exportViaMediaStore(fileName, format, frames)
        } catch (e: Exception) {
            Log.e(TAG, "Export failed", e)
            null
        }
    }

    private fun exportViaMediaStore(
        fileName: String,
        format: MediaFormat,
        frames: List<EncodedFrame>
    ): String? {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(
                MediaStore.Video.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MOVIES + "/StreamClipper"
            )
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null

        val pfd = resolver.openFileDescriptor(uri, "rw") ?: return null

        return try {
            val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackIndex = muxer.addTrack(format)
            muxer.start()

            val startTime = frames.first().presentationTimeUs
            for (frame in frames) {
                val info = frame.toBufferInfo()
                info.presentationTimeUs -= startTime
                muxer.writeSampleData(trackIndex, ByteBuffer.wrap(frame.data), info)
            }

            muxer.stop()
            muxer.release()

            // Mark file as complete
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)

            Log.d(TAG, "Clip exported: $fileName")
            fileName
        } catch (e: Exception) {
            Log.e(TAG, "Muxer error", e)
            resolver.delete(uri, null, null)
            null
        } finally {
            pfd.close()
        }
    }
}
