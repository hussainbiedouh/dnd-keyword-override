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
        var serviceRunning: Boolean = false

        fun start(ctx: Context) {
            if (serviceRunning) return
            val intent = Intent(ctx, DndStatusService::class.java)
            try {
                serviceRunning = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
            } catch (e: Exception) {
                serviceRunning = false
                android.util.Log.w("DnD Override", "Unable to start service", e)
            }
        }

        fun hideNotification(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_ID)
            // Trigger refreshVisibility on the running service instance
            // to call stopForeground(STOP_FOREGROUND_HIDE) and suppress
            // the FGS placeholder on OEMs like HyperOS.
            if (serviceRunning) {
                val intent = Intent(ctx, DndStatusService::class.java)
                intent.action = "REFRESH_VISIBILITY"
                ctx.startService(intent)
            }
        }

        fun showNotification(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(ctx))
        }

        fun stop(ctx: Context) {
            serviceRunning = false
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
        serviceRunning = true
        // REFRESH_VISIBILITY: just re-evaluate notification visibility.
        if (intent?.action == "REFRESH_VISIBILITY") {
            refreshVisibility()
            return START_STICKY
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            val n = buildNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            serviceRunning = false
            android.util.Log.w("DnD Override", "Unable to start foreground", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        refreshVisibility()
        return START_STICKY
    }

    fun refreshVisibility() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (DndOverrideService.shouldShowPersistentStatus(this)) {
            nm.notify(NOTIF_ID, buildNotification(this))
        } else {
            nm.cancel(NOTIF_ID)
            // Hide the FGS notification so it does not reappear in the shade.
            // Service stays alive to detect DnD turning on.
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopForeground(STOP_FOREGROUND_REMOVE)
        serviceRunning = false
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
