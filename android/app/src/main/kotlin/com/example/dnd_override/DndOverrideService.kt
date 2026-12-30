package com.example.dnd_override

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Locale

class DndOverrideService : NotificationListenerService() {

    companion object {
        const val PREFS_NAME = "dnd_override_prefs"
        const val KEY_KEYWORDS = "keywords"
        const val KEY_SUPPRESS_KEYWORDS = "suppressKeywords"
        const val KEY_OVERRIDE_ENABLED = "overrideEnabled"
        const val OVERRIDE_CHANNEL_ID = "dnd_override_alerts_v2"
        const val OVERRIDE_NOTIFICATION_ID = 7002
        private const val OVERRIDE_TRANSIENT_TIMEOUT_MS = 1000L
        // Heads-up alert for a real keyword match. HyperOS DnD only silences the original,
        // so the original stays in the shade and only the alert is added, then removed.
        private const val MATCH_ALERT_ID = 7003
        private const val MATCH_ALERT_TIMEOUT_MS = 6000L

        @Volatile
        private var serviceConnected: Boolean = false

        @Volatile
        private var refreshingPersistentStatus: Boolean = false

        private val handler by lazy { Handler(Looper.getMainLooper()) }
        private val outputLock = Any()
        private var pendingCancel: Runnable? = null
        private var activeRingtone: Ringtone? = null
        private var pendingRingtoneStop: Runnable? = null
        private var savedAlarmVolume: Int? = null
        private var pendingMatchAlertCancel: Runnable? = null

        fun isServiceConnected(): Boolean = serviceConnected

        fun requestRebindIfNeeded(ctx: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !serviceConnected) {
                try {
                    requestRebind(ComponentName(ctx, DndOverrideService::class.java))
                } catch (e: Exception) {
                    android.util.Log.w("DnD Override", "Unable to request rebind", e)
                }
            }
        }

        fun prefs(ctx: Context): SharedPreferences =
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun getKeywords(ctx: Context): List<String> =
            prefs(ctx).getStringSet(KEY_KEYWORDS, emptySet())?.sorted() ?: emptyList()

        fun setKeywords(ctx: Context, keywords: List<String>) {
            prefs(ctx).edit().putStringSet(KEY_KEYWORDS, keywords.toSet()).apply()
        }

        fun getSuppressKeywords(ctx: Context): List<String> =
            prefs(ctx).getStringSet(KEY_SUPPRESS_KEYWORDS, emptySet())?.sorted() ?: emptyList()

        fun setSuppressKeywords(ctx: Context, keywords: List<String>) {
            prefs(ctx).edit().putStringSet(KEY_SUPPRESS_KEYWORDS, keywords.toSet()).apply()
        }

        // Same normalization + contains rule used for real notifications in onNotificationPosted.
        fun matchesKeyword(text: String, keywords: List<String>): Boolean {
            val normalized = normalizeArabic(text.trim()).lowercase(Locale.ROOT)
            if (normalized.isEmpty()) return false
            return keywords
                .map { normalizeArabic(it.trim()).lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
                .any { normalized.contains(it) }
        }

        fun matchesAllowedKeyword(ctx: Context, text: String): Boolean =
            matchesKeyword(text, getKeywords(ctx))

        fun matchesAllowedSuppressKeyword(ctx: Context, text: String): Boolean =
            matchesKeyword(text, getSuppressKeywords(ctx))

        fun shouldOverride(text: String, triggers: List<String>, suppress: List<String>): Boolean =
            matchesKeyword(text, triggers) && !matchesKeyword(text, suppress)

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
            // Channel attributes are immutable after creation; drop v1 channels from older installs.
            nm.deleteNotificationChannel("dnd_override_alerts")
            nm.deleteNotificationChannel("dnd_override_status")
            val statusChannel = NotificationChannel(
                DndStatusService.CHANNEL_ID,
                "DnD Override Status",
                NotificationManager.IMPORTANCE_LOW,
            )
            statusChannel.description = "Shows when DnD override is active"
            statusChannel.setShowBadge(false)
            statusChannel.setBypassDnd(true)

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

        // Real keyword match: alert only. The original notification is left untouched in the
        // shade (HyperOS DnD silences rather than hides); this adds a short heads-up alert
        // on the bypass-DnD channel, then removes it.
        fun postMatchedAlert(ctx: Context) {
            synchronized(outputLock) {
                if (!isOverrideEnabled(ctx)) {
                    cancelDisabledOutput(ctx)
                    return
                }
                val appCtx = ctx.applicationContext
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                try {
                    val builder = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        Notification.Builder(appCtx, OVERRIDE_CHANNEL_ID)
                    } else {
                        Notification.Builder(appCtx)
                    }
                    val notification = builder
                        .setContentTitle("DnD Override")
                        .setContentText("Keyword matched — check your notifications")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setCategory(Notification.CATEGORY_ALARM)
                        .setAutoCancel(true)
                        .setOnlyAlertOnce(false)
                        .setPriority(Notification.PRIORITY_HIGH)
                        .build()
                    pendingMatchAlertCancel?.let { handler.removeCallbacks(it) }
                    nm.notify(MATCH_ALERT_ID, notification)
                    val cancelRunnable = Runnable {
                        synchronized(outputLock) {
                            val m = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                            m.cancel(MATCH_ALERT_ID)
                        }
                    }
                    pendingMatchAlertCancel = cancelRunnable
                    handler.postDelayed(cancelRunnable, MATCH_ALERT_TIMEOUT_MS)
                } catch (e: Exception) {
                    android.util.Log.w("DnD Override", "Matched alert failed", e)
                }
                wakeScreen(appCtx)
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
                cancelRingtoneOnly(ctx)
                pendingMatchAlertCancel?.let { handler.removeCallbacks(it) }
                pendingMatchAlertCancel = null
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(OVERRIDE_NOTIFICATION_ID)
                nm.cancel(MATCH_ALERT_ID)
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
                    cancelRingtoneOnly(ctx)
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    val r = RingtoneManager.getRingtone(ctx.applicationContext, uri)
                    activeRingtone = r
                    try { r?.streamType = AudioManager.STREAM_ALARM } catch (_: Exception) { }
                    try {
                        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                        if (savedAlarmVolume == null) savedAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                        am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
                    } catch (_: Exception) { }
                    r?.play()
                    val stopRunnable = Runnable { synchronized(outputLock) { cancelRingtoneOnly(ctx) } }
                    pendingRingtoneStop = stopRunnable
                    handler.postDelayed(stopRunnable, 10000L)
                }
            } catch (_: Exception) {
                cancelRingtoneOnly(ctx)
            }
        }

        private fun cancelRingtoneOnly(ctx: Context) {
            synchronized(outputLock) {
                pendingRingtoneStop?.let { handler.removeCallbacks(it) }
                pendingRingtoneStop = null
                try { activeRingtone?.stop() } catch (_: Exception) { }
                activeRingtone = null
                val saved = savedAlarmVolume
                if (saved != null) {
                    try {
                        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        am.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
                    } catch (_: Exception) { }
                    savedAlarmVolume = null
                }
            }
        }

        fun isDndFilterActive(filter: Int): Boolean =
            filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN

        fun isDndActive(ctx: Context): Boolean {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return isDndFilterActive(nm.currentInterruptionFilter)
        }

        fun isDuplicateNotification(
            key: String,
            text: String,
            now: Long,
            lastKey: String?,
            lastText: String?,
            lastTime: Long,
        ): Boolean = key == lastKey && text == lastText && now - lastTime < 5000L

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
                } else {
                    DndStatusService.hideNotification(ctx)
                    DndStatusService.stop(ctx)
                }
            } finally {
                refreshingPersistentStatus = false
            }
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

        private fun extractText(n: Notification): String {
            val extras = n.extras
            val parts = mutableListOf<String>()
            fun add(key: String) {
                val v = extras.get(key) as? CharSequence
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
                    val txt = b?.get("text") as? CharSequence
                    if (txt != null) parts.add(txt.toString())
                    val sender = b?.get("sender") as? CharSequence
                    if (sender != null) parts.add(sender.toString())
                }
            }
            return parts.joinToString(" ")
        }
    }

    private var lastKey: String? = null
    private var lastText: String? = null
    private var lastTime: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        serviceConnected = true
        registerNotificationChannels(this)
        refreshPersistentStatus(this)
        BootReceiver.scheduleKeepalive(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        serviceConnected = false
        requestRebindIfNeeded(this)
        refreshPersistentStatus(this)
        BootReceiver.scheduleKeepalive(this)
    }

    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        super.onInterruptionFilterChanged(interruptionFilter)
        refreshPersistentStatus(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val isOwn = sbn.packageName == packageName
        // Own persistent, transient, test, and diagnostic notifications never retrigger keywords
        // or refresh status (status posts are unguarded, so refreshing here would self-loop).
        if (isOwn) return
        refreshPersistentStatus(this)
        if (!isOverrideEnabled(this)) {
            cancelDisabledOutput(this)
            return
        }
        // Only keyword-scan incoming notifications while DnD Priority is active.
        if (!isDndActive(this)) return
        // Skip incoming calls.
        if (sbn.notification.category == Notification.CATEGORY_CALL) return
        val pkg = sbn.packageName.lowercase(Locale.ROOT)
        if (!isOwn && (pkg.contains("dialer") || pkg.contains("phone") || pkg.contains("telecom") || pkg.contains("incall"))) return

        val keywords = getKeywords(this).map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        if (keywords.isEmpty()) return

        val now = System.currentTimeMillis()
        val rawText = try { extractText(sbn.notification) } catch (_: Exception) { return }
        val combined = normalizeArabic(rawText).lowercase(Locale.ROOT)
        // Suppress wins over trigger keywords (same normalize+contains rule).
        if (matchesKeyword(combined, getSuppressKeywords(this))) return
        if (isDuplicateNotification(sbn.key, combined, now, lastKey, lastText, lastTime)) return

        val matchedKw = keywords.firstOrNull { combined.contains(normalizeArabic(it).lowercase(Locale.ROOT)) }
        if (matchedKw == null) return

        lastKey = sbn.key
        lastText = combined
        lastTime = now
        postMatchedAlert(this)
    }
}
