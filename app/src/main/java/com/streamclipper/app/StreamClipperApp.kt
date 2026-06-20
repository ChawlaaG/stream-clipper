package com.streamclipper.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class StreamClipperApp : Application() {

    companion object {
        const val CHANNEL_ID = "screen_record_channel"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen Recording",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Notification for active screen recording buffer"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }
}
