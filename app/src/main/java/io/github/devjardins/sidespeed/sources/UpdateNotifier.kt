package io.github.devjardins.sidespeed.sources

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import io.github.devjardins.sidespeed.MainActivity
import io.github.devjardins.sidespeed.R

/**
 * Android glue for source-update notifications: the channel, the permission read,
 * and one notification per update. There is no logic here to test beyond construction.
 */
class UpdateNotifier(private val context: Context) {
    fun post(update: SourceUpdate, label: String) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    appContext.getString(R.string.notify_channel_updates),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val id = notificationId(update.packageName)
        val intent = Intent(appContext, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_APP, update.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            appContext,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(appContext, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(appContext)
        }
        manager.notify(
            id,
            builder
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(appContext.getString(R.string.notify_update_title, label))
                .setContentText(appContext.getString(R.string.notify_update_text, update.versionName))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** Reports what an unattended install did, replacing that app's update notification. */
    fun postResult(kind: AutoResult, pkg: String, label: String, versionName: String) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    appContext.getString(R.string.notify_channel_updates),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val id = notificationId(pkg)
        val intent = Intent(appContext, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_APP, pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            appContext,
            id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (title, text) = when (kind) {
            AutoResult.UPDATED -> appContext.getString(R.string.notify_auto_updated_title, label) to
                appContext.getString(R.string.notify_auto_updated_text, versionName)
            AutoResult.FAILED -> appContext.getString(R.string.notify_auto_failed_title, label) to
                appContext.getString(R.string.notify_auto_failed_text)
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(appContext, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(appContext)
        }
        manager.notify(
            id,
            builder
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        const val CHANNEL_ID = "app_updates"

        /** Stable per-package id, so a newer version replaces the older notification. */
        fun notificationId(packageName: String): Int = 0x5000 + (packageName.hashCode() and 0xFFF)

        fun canNotify(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33) {
                return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            }
            return context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true
        }
    }
}
