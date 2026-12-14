package com.claristatus.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import io.github.artcraftandroid.capcraft.CapCraftEngine

/**
 * Application: starts the CapCraft engine init asynchronously in
 * onCreate (reopen slice 1) so the native-library load overlaps
 * activity creation instead of starting after the home header
 * composes. init() itself launches on an IO scope and returns at
 * once; nothing here blocks on it, and Quick Post never waits for it.
 */
class ClariStatusApp : Application() {

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "claristatus_processing_channel"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        CapCraftEngine.init(this)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = getString(R.string.channel_name)
            val descriptionText = getString(R.string.channel_description)
            val importance = NotificationManager.IMPORTANCE_LOW
            val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, name, importance).apply {
                description = descriptionText
                setShowBadge(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }
}
