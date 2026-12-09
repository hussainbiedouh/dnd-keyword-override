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
        const val CHANNEL_ID = "dnd_override_status"
        const val NOTIF_ID = 7001

        @Volatile
        var persistentShown: Boolean = false

        fun start(ctx: Context) {
            if (persistentShown) return

            val intent = Intent(ctx, DndStatusService::class.java)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            try {
                persistentShown = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            } catch (e: Exception) {
                persistentShown = false
                nm.cancel(NOTIF_ID)
                android.util.Log.w("DnD Override", "Unable to start persistent status", e)
                return
            }
        }

        fun stop(ctx: Context) {
            persistentShown = false
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
            val intent = Intent(ctx, DndStatusService::class.java)
            ctx.stopService(intent)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }

            if (!DndOverrideService.shouldShowPersistentStatus(this)) {
                persistentShown = false
                nm.cancel(NOTIF_ID)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }

            persistentShown = true
            return START_NOT_STICKY
        } catch (e: Exception) {
            persistentShown = false
            nm.cancel(NOTIF_ID)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            android.util.Log.w("DnD Override", "Unable to show persistent status", e)
            return START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopForeground(STOP_FOREGROUND_REMOVE)
        persistentShown = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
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
