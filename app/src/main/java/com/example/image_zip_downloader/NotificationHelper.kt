package com.example.image_zip_downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

class NotificationHelper(context: Context) : TranslationNotifier {

    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val appContext = context.applicationContext

    companion object {
        private const val CHANNEL_PROGRESS = "translation_progress"
        private const val CHANNEL_COMPLETE = "translation_complete"
        const val NOTIFICATION_ID_PROGRESS = 1
        private const val NOTIFICATION_ID_COMPLETE = 2
    }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS,
                "Translation Progress",
                NotificationManager.IMPORTANCE_LOW
            )
            val completeChannel = NotificationChannel(
                CHANNEL_COMPLETE,
                "Translation Complete",
                NotificationManager.IMPORTANCE_HIGH
            )
            notificationManager.createNotificationChannels(listOf(progressChannel, completeChannel))
        }
    }

    override fun start(folderName: String) {
        TranslationService.start(appContext, folderName)
    }

    /** Progress notification; also the foreground notification of [TranslationService]. */
    fun buildProgress(current: Int, total: Int, folderName: String): Notification =
        NotificationCompat.Builder(appContext, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(
                if (total > 0) "Translating: $folderName ($current / $total)"
                else "Translating: $folderName"
            )
            .setProgress(total, current, total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()

    override fun showProgress(current: Int, total: Int, folderName: String) {
        notificationManager.notify(NOTIFICATION_ID_PROGRESS, buildProgress(current, total, folderName))
    }

    override fun showCompletion(folderName: String) {
        TranslationService.stop(appContext)
        notificationManager.cancel(NOTIFICATION_ID_PROGRESS)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Translation Complete")
            .setContentText(folderName)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(NOTIFICATION_ID_COMPLETE, notification)
    }

    override fun cancel() {
        TranslationService.stop(appContext)
        notificationManager.cancel(NOTIFICATION_ID_PROGRESS)
    }
}
