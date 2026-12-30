package com.example.dnd_override

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class DndStatusService : Service() {

    companion object {
        const val CHANNEL_ID = "dnd_override_status_v2"
        const val NOTIF_ID = 7001

        fun start(ctx: Context) {
            val intent = Intent(ctx, DndStatusService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            } catch (e: Exception) {
                android.util.Log.w("DnD Override", "Unable to start service", e)
            }
        }

        fun showNotification(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(ctx))
        }

        fun hideNotification(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
        }

        fun stop(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
            val intent = Intent(ctx, DndStatusService::class.java)
            ctx.stopService(intent)
        }

        private fun buildNotification(ctx: Context): Notification {
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(ctx, CHANNEL_ID)
            } else {
                Notification.Builder(ctx)
            }
            return builder
                .setContentTitle("DnD Override active")
                .setContentText("Monitoring notifications for keywords")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setAutoCancel(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setPriority(Notification.PRIORITY_HIGH)
                .build()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DndOverrideService.registerNotificationChannels(this)
        try {
            val n = buildNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            android.util.Log.w("DnD Override", "Unable to start foreground", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Sync notification visibility to current state.
        syncVisibility()
        return START_STICKY
    }

    private fun syncVisibility() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (DndOverrideService.shouldShowPersistentStatus(this)) {
            nm.notify(NOTIF_ID, buildNotification(this))
        } else {
            nm.cancel(NOTIF_ID)
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
