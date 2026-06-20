package com.streamclipper.app.recording

import android.media.MediaCodec

/**
 * Represents a single encoded H.264 video frame stored in the rolling buffer.
 * Contains the raw NAL unit data and timing/flag metadata needed for muxing.
 */
data class EncodedFrame(
    val data: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int,
    val size: Int
) {
    fun toBufferInfo(): MediaCodec.BufferInfo {
        return MediaCodec.BufferInfo().apply {
            offset = 0
            this.size = this@EncodedFrame.size
            presentationTimeUs = this@EncodedFrame.presentationTimeUs
            flags = this@EncodedFrame.flags
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedFrame) return false
        return presentationTimeUs == other.presentationTimeUs && flags == other.flags
    }

    override fun hashCode(): Int {
        return (presentationTimeUs xor flags.toLong()).toInt()
    }
}
