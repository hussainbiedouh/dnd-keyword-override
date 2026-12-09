package com.example.dnd_override

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val channelName = "dnd_override/channel"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DndOverrideService.registerNotificationChannels(this)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName).setMethodCallHandler { call, result ->
            when (call.method) {
                "getKeywords" -> result.success(DndOverrideService.getKeywords(this))
                "addKeyword" -> {
                    val kw = call.argument<String>("keyword")?.trim().orEmpty()
                    if (kw.isNotEmpty()) {
                        val set = DndOverrideService.getKeywords(this).toMutableSet()
                        set.add(kw)
                        DndOverrideService.setKeywords(this, set.toList())
                    }
                    result.success(DndOverrideService.getKeywords(this))
                }
                "removeKeyword" -> {
                    val kw = call.argument<String>("keyword").orEmpty()
                    val set = DndOverrideService.getKeywords(this).toMutableSet()
                    set.remove(kw)
                    DndOverrideService.setKeywords(this, set.toList())
                    result.success(DndOverrideService.getKeywords(this))
                }
                "setKeywords" -> {
                    val list = call.argument<List<String>>("keywords") ?: emptyList()
                    DndOverrideService.setKeywords(this, list)
                    result.success(DndOverrideService.getKeywords(this))
                }
                "isNotificationAccessGranted" -> result.success(isNotificationAccessGranted() || DndOverrideService.isServiceConnected())
                "isServiceConnected" -> result.success(DndOverrideService.isServiceConnected())
                "isOverrideEnabled" -> result.success(DndOverrideService.isOverrideEnabled(this))
                "setOverrideEnabled" -> {
                    val enabled = call.argument<Boolean>("enabled") ?: true
                    DndOverrideService.setOverrideEnabled(this, enabled)
                    result.success(DndOverrideService.isOverrideEnabled(this))
                }
                "getLastDebugInfo" -> result.success(DndOverrideService.lastDebugInfo)
                "openNotificationAccessSettings" -> {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    result.success(true)
                }
                "isDndAccessGranted" -> {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    result.success(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) nm.isNotificationPolicyAccessGranted else true)
                }
                "openDndAccessSettings" -> {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    result.success(true)
                }
                "isIgnoringBatteryOptimizations" -> {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    result.success(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) pm.isIgnoringBatteryOptimizations(packageName) else true)
                }
                "requestIgnoreBatteryOptimizations" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:$packageName")
                        }
                        startActivity(intent)
                    }
                    result.success(true)
                }
                "getDefaultRingtoneTitle" -> {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    val r = RingtoneManager.getRingtone(this, uri)
                    result.success(r?.getTitle(this))
                }
                "sendTestNotification" -> {
                    val keyword = call.argument<String>("keyword")?.trim().orEmpty().ifEmpty { "test" }
                    val ringtone = call.argument<Boolean>("ringtone") ?: false
                    result.success(sendTestNotification(keyword, ringtone))
                }
                "playTestSound" -> result.success(playTestSound())
                "playTestRingtone" -> result.success(playTestRingtone())
                "showStatusNotification" -> result.success(showStatusNotification())
                "clearStatusNotification" -> result.success(clearStatusNotification())
                "requestNotificationPermission" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
                    }
                    result.success(true)
                }
                else -> result.notImplemented()
            }
        }
    }

    private fun isNotificationAccessGranted(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        // Robust check: match either the full component name or just the service class name.
        val cn = ComponentName(this, DndOverrideService::class.java)
        if (flat.split(":").any { it.equals(cn.flattenToString(), ignoreCase = true) }) return true
        return flat.contains("DndOverrideService", ignoreCase = true)
    }

    private fun sendTestNotification(keyword: String, ringtone: Boolean): Boolean {
        if (!DndOverrideService.isOverrideEnabled(this)) {
            DndOverrideService.cancelDisabledOutput(this)
            return false
        }
        return try {
            if (ringtone) {
                DndOverrideService.playRingtoneOnly(this)
            } else {
                DndOverrideService.triggerOverride(this, keepVisible = true)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun playTestSound(): Boolean {
        if (!DndOverrideService.isOverrideEnabled(this)) {
            DndOverrideService.cancelDisabledOutput(this)
            return false
        }
        DndOverrideService.triggerOverride(this)
        return true
    }

    private fun playTestRingtone(): Boolean {
        if (!DndOverrideService.isOverrideEnabled(this)) {
            DndOverrideService.cancelDisabledOutput(this)
            return false
        }
        DndOverrideService.playRingtoneOnly(this)
        return true
    }

    private fun showStatusNotification(): Boolean {
        if (!DndOverrideService.isOverrideEnabled(this)) {
            DndOverrideService.cancelDisabledOutput(this)
            return false
        }
        DndOverrideService.showPersistentStatus(this)
        return true
    }

    private fun clearStatusNotification(): Boolean {
        if (!DndOverrideService.isOverrideEnabled(this)) {
            DndOverrideService.cancelDisabledOutput(this)
            return false
        }
        DndOverrideService.clearPersistentStatus(this)
        return true
    }
}
