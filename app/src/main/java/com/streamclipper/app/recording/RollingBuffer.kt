package com.streamclipper.app.recording

import android.media.MediaCodec
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Thread-safe circular buffer that holds the most recent 30 seconds of
 * encoded H.264 frames in memory.
 *
 * Design decisions:
 * - Uses ConcurrentLinkedDeque for lock-free thread safety between the
 *   encoder drain thread and the UI/export thread.
 * - Codec-specific data (SPS/PPS) is stored separately since it is
 *   needed by MediaMuxer but is not timestamped video data.
 * - After trimming by time, the buffer is further trimmed to start at
 *   a keyframe to prevent video corruption on export.
 */
class RollingBuffer(
    private val maxDurationUs: Long = 30_000_000L // 30 seconds
) {
    private val frames = ConcurrentLinkedDeque<EncodedFrame>()
    private var codecSpecificData: List<EncodedFrame> = emptyList()

    val frameCount: Int get() = frames.size

    val bufferDurationMs: Long
        get() {
            if (frames.isEmpty()) return 0
            val first = frames.peekFirst()?.presentationTimeUs ?: return 0
            val last = frames.peekLast()?.presentationTimeUs ?: return 0
            return (last - first) / 1000
        }

    /**
     * Add an encoded frame to the buffer.
     * Codec config frames (SPS/PPS) are stored separately.
     * After adding, the buffer is trimmed to maintain the max duration.
     */
    fun addFrame(frame: EncodedFrame) {
        if (frame.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
            codecSpecificData = codecSpecificData + frame
            return
        }
        frames.addLast(frame)
        trimBuffer()
    }

    private fun trimBuffer() {
        if (frames.size < 2) return
        val newestTime = frames.peekLast()?.presentationTimeUs ?: return

        // Remove frames older than maxDurationUs
        while (frames.size > 1) {
            val oldest = frames.peekFirst() ?: break
            if (newestTime - oldest.presentationTimeUs > maxDurationUs) {
                frames.pollFirst()
            } else {
                break
            }
        }

        // Ensure buffer starts with a keyframe for valid video output
        while (frames.isNotEmpty()) {
            val first = frames.peekFirst() ?: break
            if (first.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) {
                break
            }
            frames.pollFirst()
        }
    }

    /**
     * Returns a snapshot of the current buffer state for export.
     * First list = codec config data (SPS/PPS), second = video frames.
     */
    fun snapshot(): Pair<List<EncodedFrame>, List<EncodedFrame>> {
        return Pair(codecSpecificData.toList(), frames.toList())
    }

    fun clear() {
        frames.clear()
        codecSpecificData = emptyList()
    }
}
