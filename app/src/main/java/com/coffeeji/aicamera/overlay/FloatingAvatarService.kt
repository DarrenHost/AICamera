package com.coffeeji.aicamera.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.coffeeji.aicamera.MainActivity
import com.coffeeji.aicamera.R
import com.coffeeji.aicamera.avatar.VirtualmanRenderBus
import com.coffeeji.aicamera.pipeline.RecognitionEngine
import com.coffeeji.aicamera.state.RecognitionStatusBus
import com.coffeeji.aicamera.vision.VisionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 常驻前台服务：开机即执行耗时的模型初始化，模型加载完成后立即启动摄像头开始识别，
 * 持有全局悬浮数字人，并把初始化进度与识别摘要转发给浮窗角标。
 *
 * 模型实例由 [VisionEngine] 进程级持有，摄像头与检测流水线由 [RecognitionEngine] 持有，
 * MainActivity 只订阅共享状态；关闭页面不会中断识别，也不会重复绑定同一个相机。
 */
class FloatingAvatarService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var overlay: AvatarOverlayContainer? = null
    private var overlayGranted = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        // 服务（重新）启动时清空旧摘要，RecognitionEngine 会周期性重新发布真实状态
        RecognitionStatusBus.standby()
        createNotificationChannel()
        // manifest 已声明 foregroundServiceType=camera|specialUse，两参数重载会采用全部类型
        startForegroundWithFallback()

        // 耗时的模型与检测器加载由服务承担：开机即开始，不依赖 Activity 是否打开
        VisionEngine.startInitialization(this)

        scope.launch {
            RecognitionStatusBus.status.collect { status ->
                overlay?.updateStatus(status)
            }
        }
        scope.launch {
            VisionEngine.state.collect { state ->
                overlay?.updateInitState(state)
                // 模型加载完成即启动摄像头识别；页面未打开也会开始，Activity 只观察结果
                if (state.done && state.error == null) {
                    RecognitionEngine.start(this@FloatingAvatarService)
                }
            }
        }
        // 数智人由 Activity 建流/释放；服务只根据总线切换浮窗渲染层
        scope.launch {
            VirtualmanRenderBus.state.collect { state ->
                overlay?.applyVirtualmanState(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 权限补齐、页面重新进入或服务重建时重试摄像头绑定（幂等，不重复加载模型）
        RecognitionEngine.start(this)
        when (intent?.action) {
            ACTION_HIDE -> removeOverlay()
            ACTION_SHOW, ACTION_REFRESH, null -> refreshOverlay()
            else -> refreshOverlay()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        removeOverlay()
        // 释放相机但保留模型与流水线，服务重建后可直接继续识别
        RecognitionEngine.stopCamera()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Android 14+ 从后台启动带 camera 类型的前台服务可能被拒绝，
     * 此时降级为仅 specialUse，保证服务与浮窗先起来；摄像头会在模型就绪后、
     * 或页面进入前台触发 ACTION_REFRESH 时由 [RecognitionEngine.start] 重试。
     */
    private fun startForegroundWithFallback() {
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
        } catch (e: SecurityException) {
            Log.w(TAG, "camera foreground service type rejected: ${e.message}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } catch (e2: SecurityException) {
                    Log.e(TAG, "Unable to start foreground service: ${e2.message}")
                }
            }
        }
    }

    /** 幂等：已挂载则只刷新通知，未授权则移除并提示 */
    private fun refreshOverlay() {
        overlayGranted = Settings.canDrawOverlays(this)
        if (!overlayGranted) {
            removeOverlay()
            updateNotification()
            Log.i(TAG, "SYSTEM_ALERT_WINDOW not granted, overlay hidden")
            return
        }

        if (overlay == null) {
            try {
                val container = AvatarOverlayContainer(this).apply {
                    updateStatus(RecognitionStatusBus.status.value)
                    // 浮窗可能在初始化完成之后才挂载，主动同步一次当前进度/完成态
                    updateInitState(VisionEngine.state.value)
                    setOnAvatarClickListener { openMainPage() }
                    // 服务重建时若数智人仍在建流，直接恢复云渲染层
                    applyVirtualmanState(VirtualmanRenderBus.state.value)
                }
                val (x, y) = AvatarOverlayContainer.savedPosition(this@FloatingAvatarService)
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    this.x = x
                    this.y = y
                }
                windowManager.addView(container, params)
                overlay = container
                Log.i(TAG, "Overlay attached at ($x, $y)")
            } catch (e: Exception) {
                overlay?.detach()
                overlay = null
                Log.e(TAG, "addView failed: ${e.message}")
            }
        }
        updateNotification()
    }

    private fun removeOverlay() {
        val view = overlay ?: return
        overlay = null
        view.detach()
        try {
            windowManager.removeView(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "removeView skipped: ${e.message}")
        }
    }

    private fun openMainPage() {
        val intent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        try {
            startActivity(intent)
            Log.i(TAG, "Opening main page from avatar")
        } catch (e: Exception) {
            // 少数 ROM 在后台限制 Activity 启动，常驻通知的 contentIntent 仍可进入
            Log.w(TAG, "Unable to open main page: ${e.message}")
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.avatar_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.avatar_channel_desc)
            setSound(null, null)
            enableVibration(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (overlayGranted) {
            getString(R.string.avatar_notification_running)
        } else {
            getString(R.string.avatar_notification_overlay_required)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ai)
            .setContentTitle(getString(R.string.avatar_notification_title))
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification() {
        try {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            Log.w(TAG, "Notification update failed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "FloatingAvatarService"
        private const val CHANNEL_ID = "ai_avatar_foreground"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_SHOW = "com.coffeeji.aicamera.action.SHOW_AVATAR"
        const val ACTION_REFRESH = "com.coffeeji.aicamera.action.REFRESH_AVATAR"
        const val ACTION_HIDE = "com.coffeeji.aicamera.action.HIDE_AVATAR"

        /** 确保服务已运行并刷新浮窗（开机与手动启动两条路径共用） */
        fun ensureRunning(context: Context) {
            val intent = Intent(context, FloatingAvatarService::class.java)
                .setAction(ACTION_REFRESH)
            try {
                androidx.core.content.ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to ensure service running: ${e.message}")
            }
        }
    }
}
