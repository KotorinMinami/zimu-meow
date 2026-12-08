package com.kotori.ytsub

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings

/** 无障碍服务状态检测、掉线自动恢复，以及各家系统的保活设置入口。 */
object AccessibilityGuard {

    enum class State { RUNNING, ENABLED_NOT_RUNNING, DISABLED }

    const val GRANT_COMMAND = "adb shell pm grant com.kotori.ytsub android.permission.WRITE_SECURE_SETTINGS"

    private fun component(ctx: Context) = ComponentName(ctx, SubtitleAccessibilityService::class.java)

    private fun enabledList(ctx: Context): List<String> =
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() }

    fun state(ctx: Context): State = when {
        SubtitleAccessibilityService.isRunning -> State.RUNNING
        enabledList(ctx).any { ComponentName.unflattenFromString(it) == component(ctx) } -> State.ENABLED_NOT_RUNNING
        else -> State.DISABLED
    }

    /** 是否已通过 adb 授予 WRITE_SECURE_SETTINGS（授予后可自动恢复）。 */
    fun canAutoFix(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /**
     * 服务没在运行时，重新写入无障碍设置让系统重新绑定。
     * 「显示已开启但没运行」时必须先移除再加回，系统才会重新拉起服务。
     * 返回 true 表示已发起恢复（结果稍后由服务连接体现）。
     */
    fun tryAutoFix(ctx: Context): Boolean {
        if (SubtitleAccessibilityService.isRunning || !canAutoFix(ctx)) return false
        val cr = ctx.contentResolver
        val me = component(ctx)
        val others = enabledList(ctx).filter { ComponentName.unflattenFromString(it) != me }
        return try {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    Settings.Secure.putString(
                        cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me.flattenToString()).joinToString(":"),
                    )
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                }
            }, 400)
            HealthLog.add(ctx, "自动恢复无障碍服务")
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun isIgnoringBatteryOptimizations(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

    fun requestIgnoreBatteryOptimizations(activity: Activity) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${activity.packageName}"))
        if (!tryStart(activity, direct)) tryStart(activity, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    /** 依次尝试各厂商的自启动 / 后台管理页面，都打不开就去应用详情。 */
    fun openAutostartSettings(activity: Activity) {
        for (cn in AUTOSTART_PAGES) {
            if (tryStart(activity, Intent().setComponent(cn))) return
        }
        openAppDetails(activity)
    }

    fun openAppDetails(activity: Activity) {
        tryStart(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }

    private fun tryStart(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }

    private val AUTOSTART_PAGES = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        ComponentName("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
        ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
    )
}
