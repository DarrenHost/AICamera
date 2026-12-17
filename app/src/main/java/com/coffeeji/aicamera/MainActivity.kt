package com.coffeeji.aicamera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.coffeeji.aicamera.avatar.VirtualmanConfig
import com.coffeeji.aicamera.avatar.VirtualmanDebugActivity
import com.coffeeji.aicamera.avatar.VirtualmanRenderer
import com.coffeeji.aicamera.overlay.FloatingAvatarService
import com.coffeeji.aicamera.ui.CameraScreen
import com.coffeeji.aicamera.ui.theme.MainActivityTheme

class MainActivity : ComponentActivity() {

    private var hasPermission = mutableStateOf(false)
    private var overlayGranted = mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission.value = granted }

    private val notificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 前台服务不依赖通知权限，结果无需额外处理 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshPermissions()

        // 开机自启与手动启动两条路径共用同一个幂等刷新入口
        FloatingAvatarService.ensureRunning(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            MainActivityTheme {
                val viewModel: CameraViewModel = viewModel()
                CameraScreen(
                    viewModel = viewModel,
                    hasPermission = hasPermission.value,
                    onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    overlayGranted = overlayGranted.value,
                    onRequestOverlayPermission = ::openOverlaySettings,
                    onClose = ::closePage,
                    onOpenVirtualmanDebug = ::openVirtualmanDebug
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        // 从系统悬浮窗设置页返回后重新校验，授权成功即可立即显示浮窗
        FloatingAvatarService.ensureRunning(this)
        // 悬浮窗是云渲染的宿主：授权后才建流；已建流时 start 内部幂等跳过
        if (overlayGranted.value) {
            VirtualmanRenderer.start(this, VirtualmanConfig.load(this))
        }
    }

    override fun onDestroy() {
        // 官方约定：Activity 销毁前释放 TRTC/WebSocket，浮窗自动回退自绘机器人
        VirtualmanRenderer.close()
        super.onDestroy()
    }

    private fun refreshPermissions() {
        hasPermission.value = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        overlayGranted.value = Settings.canDrawOverlays(this)
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to open overlay settings: ${e.message}")
        }
    }

    /**
     * 只结束当前页面，不退出应用：
     * 先释放数智人流（TRTC/WebSocket），浮窗回退为自绘机器人；
     * 不调用 finishAffinity / finishAndRemoveTask / System.exit / killProcess，
     * 前台服务 FloatingAvatarService、已加载模型与摄像头识别继续运行，
     * 之后点击浮窗或通知即可重新打开本页面并重新建流。
     */
    private fun openVirtualmanDebug() {
        startActivity(Intent(this, VirtualmanDebugActivity::class.java))
    }

    private fun closePage() {
        VirtualmanRenderer.close()
        finish()
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
