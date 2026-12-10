package com.example.dnd_override

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class DndOverrideService : NotificationListenerService() {

    companion object {
        const val PREFS_NAME = "dnd_override_prefs"
        const val KEY_KEYWORDS = "keywords"
        const val KEY_OVERRIDE_ENABLED = "overrideEnabled"
        const val OVERRIDE_CHANNEL_ID = "dnd_override_alerts"
        const val OVERRIDE_NOTIFICATION_ID = 7002
        private const val OVERRIDE_TRANSIENT_TIMEOUT_MS = 1000L

        @Volatile
        private var serviceConnected: Boolean = false

        @Volatile
        var lastDebugInfo: String = "none"

        @Volatile
        private var refreshingPersistentStatus: Boolean = false

        private val handler by lazy { Handler(Looper.getMainLooper()) }
        private val outputLock = Any()
        private var pendingCancel: Runnable? = null
        private var activeRingtone: Ringtone? = null
        private var pendingRingtoneStop: Runnable? = null

        fun isServiceConnected(): Boolean = serviceConnected

        fun prefs(ctx: Context): SharedPreferences =
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun getKeywords(ctx: Context): List<String> =
            prefs(ctx).getStringSet(KEY_KEYWORDS, emptySet())?.toList() ?: emptyList()

        fun setKeywords(ctx: Context, keywords: List<String>) {
            prefs(ctx).edit().putStringSet(KEY_KEYWORDS, keywords.toSet()).apply()
        }

        fun isOverrideEnabled(ctx: Context): Boolean =
            prefs(ctx).getBoolean(KEY_OVERRIDE_ENABLED, true)

        fun setOverrideEnabled(ctx: Context, enabled: Boolean) {
            synchronized(outputLock) {
                prefs(ctx).edit().putBoolean(KEY_OVERRIDE_ENABLED, enabled).apply()
                if (enabled) {
                    refreshPersistentStatus(ctx)
                } else {
                    cancelDisabledOutput(ctx)
                }
            }
        }

        fun normalizeArabic(s: String): String {
            var t = s
            t = t.replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
            t = t.replace("\u0640", "")
            t = t.replace(Regex("[\u0622\u0623\u0625]"), "\u0627")
            t = t.replace("\u0624", "\u0648")
            t = t.replace("\u0626", "\u064A")
            t = t.replace("\u0621", "")
            t = t.replace("\u0649", "\u064A")
            t = t.replace("\u0629", "\u0647")
            return t
        }

        fun registerNotificationChannels(ctx: Context) {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return

            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val statusChannel = NotificationChannel(
                DndStatusService.CHANNEL_ID,
                "DnD Override Status",
                NotificationManager.IMPORTANCE_HIGH,
            )
            statusChannel.description = "Shows when DnD override is active"
            statusChannel.setShowBadge(false)

            val overrideChannel = NotificationChannel(
                OVERRIDE_CHANNEL_ID,
                "DnD Override",
                NotificationManager.IMPORTANCE_HIGH,
            )
            overrideChannel.description = "Keyword and test output"
            overrideChannel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), null)
            overrideChannel.enableVibration(true)
            overrideChannel.setBypassDnd(true)

            nm.createNotificationChannel(statusChannel)
            nm.createNotificationChannel(overrideChannel)
        }

        fun triggerOverride(ctx: Context, keepVisible: Boolean = false) {
            synchronized(outputLock) {
                if (!isOverrideEnabled(ctx)) {
                    cancelDisabledOutput(ctx)
                    return
                }

                val appCtx = ctx.applicationContext
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val builder = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    Notification.Builder(appCtx, OVERRIDE_CHANNEL_ID)
                } else {
                    Notification.Builder(appCtx)
                }
                val notification = builder
                    .setContentTitle("DnD Override")
                    .setContentText("DnD Override")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setOnlyAlertOnce(false)
                    .setOngoing(false)
                    .setAutoCancel(!keepVisible)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .build()
                cancelTransientOverride(appCtx)
                if (!isOverrideEnabled(appCtx)) {
                    cancelDisabledOutput(appCtx)
                    return
                }
                nm.notify(OVERRIDE_NOTIFICATION_ID, notification)
                wakeScreen(appCtx)

                if (!keepVisible) {
                    val cancelRunnable = Runnable { cancelTransientOverride(appCtx) }
                    pendingCancel = cancelRunnable
                    handler.postDelayed(cancelRunnable, OVERRIDE_TRANSIENT_TIMEOUT_MS)
                }
                refreshPersistentStatus(appCtx)
            }
        }

        fun cancelTransientOverride(ctx: Context) {
            synchronized(outputLock) {
                pendingCancel?.let { handler.removeCallbacks(it) }
                pendingCancel = null
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(OVERRIDE_NOTIFICATION_ID)
            }
        }

        fun cancelDisabledOutput(ctx: Context) {
            synchronized(outputLock) {
                cancelTransientOverride(ctx)
                cancelRingtoneOnly()
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(OVERRIDE_NOTIFICATION_ID)
                DndStatusService.stop(ctx)
                refreshPersistentStatus(ctx)
            }
        }

        fun playRingtoneOnly(ctx: Context) {
            if (!isOverrideEnabled(ctx)) {
                cancelDisabledOutput(ctx)
                return
            }
            try {
                synchronized(outputLock) {
                    if (!isOverrideEnabled(ctx)) {
                        cancelDisabledOutput(ctx)
                        return
                    }
                    cancelRingtoneOnly()
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    val r = RingtoneManager.getRingtone(ctx.applicationContext, uri)
                    activeRingtone = r
                    try { r?.streamType = AudioManager.STREAM_ALARM } catch (_: Exception) { }
                    try {
                        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                        am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
                    } catch (_: Exception) { }
                    r?.play()
                    val stopRunnable = Runnable { synchronized(outputLock) { cancelRingtoneOnly() } }
                    pendingRingtoneStop = stopRunnable
                    handler.postDelayed(stopRunnable, 10000L)
                }
            } catch (_: Exception) {
                cancelRingtoneOnly()
            }
        }

        private fun cancelRingtoneOnly() {
            synchronized(outputLock) {
                pendingRingtoneStop?.let { handler.removeCallbacks(it) }
                pendingRingtoneStop = null
                try { activeRingtone?.stop() } catch (_: Exception) { }
                activeRingtone = null
            }
        }

        fun isDndActive(ctx: Context): Boolean {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        }

        fun shouldShowPersistentStatus(ctx: Context): Boolean =
            shouldShowPersistentStatus(
                overrideEnabled = isOverrideEnabled(ctx),
                serviceConnected = serviceConnected,
                dndActive = isDndActive(ctx),
            )

        fun shouldShowPersistentStatus(
            overrideEnabled: Boolean,
            serviceConnected: Boolean,
            dndActive: Boolean,
        ): Boolean = overrideEnabled && serviceConnected && dndActive

        fun refreshPersistentStatus(ctx: Context) {
            if (refreshingPersistentStatus) return
            refreshingPersistentStatus = true
            try {
                if (shouldShowPersistentStatus(ctx)) {
                    DndStatusService.start(ctx)
                    DndStatusService.showNotification(ctx)
                } else if (!isOverrideEnabled(ctx)) {
                    cancelTransientOverride(ctx)
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(OVERRIDE_NOTIFICATION_ID)
                    DndStatusService.hideNotification(ctx)
                } else {
                    DndStatusService.hideNotification(ctx)
                }
            } finally {
                refreshingPersistentStatus = false
            }
        }

        fun showPersistentStatus(ctx: Context) {
            if (!isOverrideEnabled(ctx)) {
                cancelDisabledOutput(ctx)
                return
            }
            refreshPersistentStatus(ctx)
        }

        fun clearPersistentStatus(ctx: Context) {
            if (!isOverrideEnabled(ctx)) {
                cancelDisabledOutput(ctx)
                return
            }
            refreshPersistentStatus(ctx)
        }

        private fun wakeScreen(ctx: Context) {
            try {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                    "dnd_override:wakelock"
                )
                wl.acquire(10 * 1000L)
            } catch (_: Exception) { }
        }
    }

    private var lastKey: String? = null
    private var lastTime: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        serviceConnected = true
        refreshPersistentStatus(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        serviceConnected = false
        refreshPersistentStatus(this)
    }

    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        super.onInterruptionFilterChanged(interruptionFilter)
        refreshPersistentStatus(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        refreshPersistentStatus(this)
        val isOwn = sbn.packageName == packageName
        // Own persistent, transient, test, and diagnostic notifications never retrigger keywords.
        if (isOwn) return
        if (!isOverrideEnabled(this)) {
            cancelDisabledOutput(this)
            return
        }
        // Only keyword-scan incoming notifications while DnD Priority is active.
        if (!isDndActive(this)) {
            lastDebugInfo = "SKIPPED: DnD Priority not active (real notif)"
            return
        }
        // Skip incoming calls.
        if (sbn.notification.category == Notification.CATEGORY_CALL) return
        val pkg = sbn.packageName.lowercase()
        if (!isOwn && (pkg.contains("dialer") || pkg.contains("phone") || pkg.contains("telecom") || pkg.contains("incall"))) return

        val keywords = getKeywords(this).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (keywords.isEmpty()) {
            lastDebugInfo = "SKIPPED: no keywords stored"
            return
        }

        val now = System.currentTimeMillis()
        if (sbn.key == lastKey && now - lastTime < 5000L) return

        val combined = normalizeArabic(extractText(sbn.notification)).lowercase()
        val matchedKw = keywords.firstOrNull { combined.contains(normalizeArabic(it).lowercase()) }
        if (matchedKw == null) {
            lastDebugInfo = "NO MATCH: combined=[$combined] keywords=$keywords"
            return
        }
        lastDebugInfo = "MATCHED: [$matchedKw] combined=[$combined]"

        lastKey = sbn.key
        lastTime = now
        triggerOverride(this)
    }

    private fun extractText(n: Notification): String {
        val extras = n.extras
        val parts = mutableListOf<String>()
        fun add(key: String) {
            val v = extras.getCharSequence(key)
            if (v != null) parts.add(v.toString())
        }
        add(Notification.EXTRA_TITLE)
        add(Notification.EXTRA_TEXT)
        add(Notification.EXTRA_BIG_TEXT)
        add(Notification.EXTRA_SUB_TEXT)
        add(Notification.EXTRA_SUMMARY_TEXT)
        add(Notification.EXTRA_INFO_TEXT)
        val msgs = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (msgs != null) {
            for (m in msgs) {
                val b = m as? android.os.Bundle
                val txt = b?.getCharSequence("text")
                if (txt != null) parts.add(txt.toString())
                val sender = b?.getCharSequence("sender")
                if (sender != null) parts.add(sender.toString())
            }
        }
        return parts.joinToString(" ")
    }
}
