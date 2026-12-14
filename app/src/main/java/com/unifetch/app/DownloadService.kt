package com.unifetch.app

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.unifetch.app.util.NotificationUtil
import com.unifetch.app.util.NotificationUtil.SERVICE_NOTIFICATION_ID

private const val TAG = "DownloadService"

/**
 * Keeps the app alive while downloads run, by showing the "downloading" notification.
 *
 * Android 12 and later only let an app start this kind of service while it is on screen. A download
 * can start a moment after the app left the screen (for example after sharing a link from another
 * app, or when a queued or retried download begins), and Android then refuses. That used to crash
 * the app. Now the download just carries on, and the notification is shown the next time the app is
 * opened (see [ensureForeground]).
 */
class DownloadService : Service() {

    private var inForeground = false

    override fun onBind(intent: Intent): IBinder {
        ensureForeground()
        return DownloadServiceBinder()
    }

    /** Shows the service notification if it isn't showing yet. Safe to call at any time. */
    fun ensureForeground() {
        if (inForeground) return
        inForeground =
            runCatching {
                    val pendingIntent: PendingIntent =
                        Intent(this, MainActivity::class.java).let { notificationIntent ->
                            PendingIntent.getActivity(
                                this,
                                0,
                                notificationIntent,
                                PendingIntent.FLAG_IMMUTABLE,
                            )
                        }
                    val notification = NotificationUtil.makeServiceNotification(pendingIntent)
                    startForeground(SERVICE_NOTIFICATION_ID, notification)
                }
                .onFailure { Log.w(TAG, "Foreground start not allowed right now", it) }
                .isSuccess
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.d(TAG, "onUnbind: ")
        inForeground = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
        stopSelf()
        return super.onUnbind(intent)
    }

    inner class DownloadServiceBinder : Binder() {
        fun getService(): DownloadService = this@DownloadService
    }
}
