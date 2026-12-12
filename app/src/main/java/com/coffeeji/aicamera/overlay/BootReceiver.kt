package com.coffeeji.aicamera.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * 开机自启入口。BOOT_COMPLETED 属于 Android 12+ 允许启动前台服务的豁免场景，
 * 这里只做一件事：把常驻数字人服务拉起，不做耗时操作，也不使用 goAsync。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == null || action !in BOOT_ACTIONS) {
            Log.d(TAG, "Ignored non-boot action: $action")
            return
        }

        val service = Intent(context, FloatingAvatarService::class.java).apply {
            setAction(FloatingAvatarService.ACTION_SHOW)
        }
        try {
            ContextCompat.startForegroundService(context, service)
            Log.i(TAG, "Floating avatar service requested by $action")
        } catch (e: Exception) {
            // 部分 ROM 对后台启动前台服务更严格，记录后等待用户手动打开 App 补拉
            Log.w(TAG, "Unable to start foreground service from boot: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
