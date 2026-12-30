package com.example.dnd_override

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
                "getSuppressKeywords" -> result.success(DndOverrideService.getSuppressKeywords(this))
                "addSuppressKeyword" -> {
                    val kw = call.argument<String>("keyword")?.trim().orEmpty()
                    if (kw.isNotEmpty()) {
                        val set = DndOverrideService.getSuppressKeywords(this).toMutableSet()
                        set.add(kw)
                        DndOverrideService.setSuppressKeywords(this, set.toList())
                    }
                    result.success(DndOverrideService.getSuppressKeywords(this))
                }
                "removeSuppressKeyword" -> {
                    val kw = call.argument<String>("keyword").orEmpty()
                    val set = DndOverrideService.getSuppressKeywords(this).toMutableSet()
                    set.remove(kw)
                    DndOverrideService.setSuppressKeywords(this, set.toList())
                    result.success(DndOverrideService.getSuppressKeywords(this))
                }
                "isNotificationAccessGranted" -> result.success(isNotificationAccessGranted())
                "isServiceConnected" -> result.success(DndOverrideService.isServiceConnected())
                "isOverrideEnabled" -> result.success(DndOverrideService.isOverrideEnabled(this))
                "setOverrideEnabled" -> {
                    val enabled = call.argument<Boolean>("enabled") ?: true
                    DndOverrideService.setOverrideEnabled(this, enabled)
                    result.success(DndOverrideService.isOverrideEnabled(this))
                }
                "openNotificationAccessSettings" -> {
                    try {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        result.success(true)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "isDndAccessGranted" -> {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    result.success(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) nm.isNotificationPolicyAccessGranted else true)
                }
                "openDndAccessSettings" -> {
                    try {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        result.success(true)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "isIgnoringBatteryOptimizations" -> {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    result.success(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) pm.isIgnoringBatteryOptimizations(packageName) else true)
                }
                "requestIgnoreBatteryOptimizations" -> {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            startActivity(intent)
                        }
                        result.success(true)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
                "sendTestNotification" -> {
                    val keyword = call.argument<String>("keyword")?.trim().orEmpty().ifEmpty { "test" }
                    val ringtone = call.argument<Boolean>("ringtone") ?: false
                    result.success(runTestOutput(keyword, ringtone))
                }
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
        val cn = ComponentName(this, DndOverrideService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return nm.isNotificationListenerAccessGranted(cn)
        }
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(":").any { it.equals(cn.flattenToString(), ignoreCase = true) }
    }

    private fun runTestOutput(keyword: String, ringtone: Boolean): Map<String, Any> {
        if (!DndOverrideService.isOverrideEnabled(this)) {
            DndOverrideService.cancelDisabledOutput(this)
            return mapOf("matched" to false, "posted" to false, "suppressed" to false)
        }
        // Test output must obey the allowed list and suppress list.
        val triggerMatched = DndOverrideService.matchesAllowedKeyword(this, keyword)
        val suppressed = triggerMatched && DndOverrideService.matchesAllowedSuppressKeyword(this, keyword)
        if (!triggerMatched || suppressed) {
            return mapOf("matched" to false, "posted" to false, "suppressed" to suppressed)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notificationsEnabled = Build.VERSION.SDK_INT < Build.VERSION_CODES.N || nm.areNotificationsEnabled()
        if (!notificationsEnabled) return mapOf("matched" to true, "posted" to false, "suppressed" to false)
        val posted = try {
            if (ringtone) {
                DndOverrideService.playRingtoneOnly(this)
            } else {
                DndOverrideService.triggerOverride(this, keepVisible = true)
            }
            true
        } catch (_: Exception) {
            false
        }
        return mapOf("matched" to true, "posted" to posted, "suppressed" to false)
    }
}
