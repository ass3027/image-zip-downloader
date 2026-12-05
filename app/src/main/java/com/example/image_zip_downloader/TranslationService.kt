package com.example.image_zip_downloader

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Foreground service that keeps the app eligible for network access while a
 * translation runs. Since Android 15, an app in the background without a foreground
 * service has its network blocked (requests fail with "Unable to resolve host").
 *
 * The work itself stays in [MainViewModel]; this service only holds the process in
 * the foreground state (and a partial wake lock so polling continues with the screen
 * off). It is started and stopped through [NotificationHelper].
 */
class TranslationService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val folderName = intent?.getStringExtra(EXTRA_FOLDER_NAME).orEmpty()
        val notification: Notification = NotificationHelper(this).buildProgress(folderName, null, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NotificationHelper.NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.NOTIFICATION_ID_PROGRESS, notification)
        }

        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ImageZipDownloader:translation")
                .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        }
        return START_NOT_STICKY
    }

    /** dataSync services get a daily time limit on Android 15+; stop when it runs out. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TranslationService"
        private const val EXTRA_FOLDER_NAME = "folder_name"
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L

        fun start(context: Context, folderName: String) {
            val intent = Intent(context, TranslationService::class.java)
                .putExtra(EXTRA_FOLDER_NAME, folderName)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // e.g. ForegroundServiceStartNotAllowedException: the translation still
                // runs, it just may lose network if the app goes to the background.
                Log.w(TAG, "Could not start foreground service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TranslationService::class.java))
        }
    }
}
