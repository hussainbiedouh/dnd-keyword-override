package com.example.dnd_override

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

class BootReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_KEEPALIVE = "com.example.dnd_override.ACTION_KEEPALIVE"
        private const val KEEPALIVE_INTERVAL_MS = 15L * 60L * 1000L
        private const val REQ_KEEPALIVE = 7003

        fun scheduleKeepalive(context: Context) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                val intent = Intent(context, BootReceiver::class.java).setAction(ACTION_KEEPALIVE)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
                val pi = PendingIntent.getBroadcast(context, REQ_KEEPALIVE, intent, flags)
                val triggerAt = SystemClock.elapsedRealtime() + KEEPALIVE_INTERVAL_MS
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
            } catch (e: Exception) {
                android.util.Log.w("DnD Override", "Unable to schedule keepalive", e)
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            ACTION_KEEPALIVE,
            "android.intent.action.QUICKBOOT_POWERON" -> {
                DndOverrideService.registerNotificationChannels(context)
                DndOverrideService.refreshPersistentStatus(context)
                DndOverrideService.requestRebindIfNeeded(context)
                scheduleKeepalive(context)
            }
            else -> return
        }
    }
}
