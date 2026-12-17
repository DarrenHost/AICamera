package com.coffeeji.aicamera.avatar

import android.os.Bundle
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.coffeeji.aicamera.R
import com.coffeeji.aicamera.ui.theme.MainActivityTheme
import com.tencent.virtualman.TRTCListener
import com.tencent.virtualman.Virtualman
import com.tencent.virtualman.VirtualmanParams
import com.tencent.virtualman.data.AssetVirtualmanParams
import com.tencent.virtualman.data.ExtraInfo
import com.tencent.virtualman.data.SendTextParams
import com.tencent.virtualman.data.VirtualmanProjectParams
import com.tencent.virtualman.net.WsListener
import okhttp3.Response
import okhttp3.WebSocket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI 数字人独立调试页。
 *
 * 与首页浮窗路径隔离：这里按官方 Demo 的方式把 Virtualman 直接挂到 Activity，
 * 不依赖悬浮窗权限，用来区分“没建流”和“建流成功但浮窗没渲染”。
 */
class VirtualmanDebugActivity : ComponentActivity() {

    private val sdkView: Virtualman by lazy { Virtualman(this) }
    private var initialized = false

    private val status = mutableStateOf("准备建流")
    private val logs = mutableStateListOf<String>()
    private val inputText = mutableStateOf("你好，我是 AI 数字人，现在开始识别画面中的人物。")

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // 避免首页浮窗会话与调试会话使用同一个 project/userId 互相踢流
        VirtualmanRenderer.close()

        setContent {
            MainActivityTheme {
                DebugScreen(
                    sdkView = sdkView,
                    status = status.value,
                    logs = logs,
                    inputText = inputText.value,
                    onInputChange = { inputText.value = it },
                    onStart = ::startSession,
                    onSend = ::sendText,
                    onStop = ::stop,
                    onClose = ::closeSession,
                    onBack = ::finish
                )
            }
        }
    }

    override fun onDestroy() {
        closeSessionInternal()
        super.onDestroy()
    }

    private fun startSession() {
        val view = sdkView
        val config = VirtualmanConfig.load(this)
        if (!config.canBuildStream) {
            setStatus("配置不可用")
            appendLog("配置不可用：请检查 virtualman_config.json")
            return
        }

        closeSessionInternal()
        initialized = false
        setStatus("正在建流...")
        appendLog("init → ${config.httpOrigin.ifBlank { "默认公有云地址" }}")

        val params = VirtualmanParams().apply {
            appkey = config.appkey
            // 官方 Demo 字段名即 accesstoken（小写 t）
            accesstoken = config.accessToken
            infoVisible = false
            if (config.httpOrigin.isNotBlank()) httpOrigin = config.httpOrigin

            if (config.virtualmanProjectId.isNotBlank()) {
                virtualmanProjectParams = VirtualmanProjectParams().apply {
                    virtualmanProjectId = config.virtualmanProjectId
                    userId = config.userId
                    extraInfo = ExtraInfo().apply { alphaChannelEnable = false }
                }
            } else {
                assetVirtualmanParams = AssetVirtualmanParams().apply {
                    assetVirtualmanKey = config.assetVirtualmanKey
                    userId = config.userId
                    extraInfo = ExtraInfo().apply { alphaChannelEnable = false }
                }
            }
        }

        try {
            view.init(params, { result ->
                val text = result?.toString().orEmpty()
                appendLog("init result: $text")
                val ok = text.startsWith("success")
                runOnUiThread {
                    initialized = ok
                    setStatus(if (ok) "建流成功，等待首帧" else "建流失败")
                }
            }, object : WsListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    appendLog("WebSocket 已连接")
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    appendLog("WS: ${text.take(400)}")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    appendLog("WebSocket 失败: ${t.message}")
                    setStatus("WebSocket 失败")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    appendLog("WebSocket 已关闭: $code $reason")
                }
            })

            view.setTRTCListener(object : TRTCListener {
                override fun onFirstVideoFrame(userId: String?, streamType: Int, width: Int, height: Int) {
                    appendLog("首帧视频: ${width}x$height")
                    setStatus("已收到首帧 · ${width}x$height")
                }

                override fun onError(errCode: Int, errMsg: String?, extraInfo: android.os.Bundle?) {
                    appendLog("TRTC 错误: $errCode $errMsg")
                    setStatus("TRTC 错误: $errCode")
                }

                override fun onConnectionLost() {
                    appendLog("TRTC 连接断开")
                    setStatus("TRTC 连接断开")
                }

                override fun onConnectionRecovery() {
                    appendLog("TRTC 连接恢复")
                    setStatus("TRTC 连接恢复")
                }
            })
        } catch (e: Exception) {
            initialized = false
            setStatus("初始化异常")
            appendLog("初始化异常: ${e.message}")
        }
    }

    private fun sendText() {
        val text = inputText.value.trim()
        val view = sdkView
        if (!initialized) {
            appendLog("尚未建流成功，无法发送文本")
            return
        }
        if (text.isEmpty()) {
            appendLog("文本为空")
            return
        }
        try {
            val ok = view.sendText(SendTextParams(text = text))
            appendLog("sendText: $ok · ${text.take(40)}")
        } catch (e: Exception) {
            appendLog("sendText 异常: ${e.message}")
        }
    }

    private fun stop() {
        val view = sdkView
        try {
            val ok = view.stop()
            appendLog("stop: $ok")
        } catch (e: Exception) {
            appendLog("stop 异常: ${e.message}")
        }
    }

    private fun closeSession() {
        closeSessionInternal()
        setStatus("已手动关闭")
    }

    private fun closeSessionInternal() {
        initialized = false
        val view = sdkView
        try {
            view.close()
            appendLog("Virtualman closed")
        } catch (e: Exception) {
            appendLog("close 异常: ${e.message}")
        }
    }

    private fun setStatus(value: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            status.value = value
        } else {
            runOnUiThread { status.value = value }
        }
    }

    private fun appendLog(message: String) {
        val line = "${timeFormat.format(Date())}  $message"
        android.util.Log.d(TAG, line)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            logs.add(line)
        } else {
            runOnUiThread { logs.add(line) }
        }
    }

    private companion object {
        const val TAG = "VirtualmanDebug"
    }
}

@Composable
private fun DebugScreen(
    sdkView: Virtualman,
    status: String,
    logs: List<String>,
    inputText: String,
    onInputChange: (String) -> Unit,
    onStart: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E14))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "AI 数字人调试",
                color = Color(0xFF00E5FF),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Button(onClick = onBack) {
                Text("返回")
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF111827))
                .padding(12.dp)
        ) {
            Text("状态：$status", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "说明：视频由云端推流；建流成功但无人物时，请看下方首帧与 WS 错误。",
                color = Color(0xFF9CA3AF),
                fontSize = 11.sp
            )
        }

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black),
            factory = { context ->
                FrameLayout(context).apply {
                    // 复用 Activity 持有的实例；配置变化重建容器时先摘下旧 parent
                    (sdkView.parent as? ViewGroup)?.removeView(sdkView)
                    addView(
                        sdkView,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
            }
        )

        OutlinedTextField(
            value = inputText,
            onValueChange = onInputChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("驱动文本") },
            singleLine = true
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = onStart, modifier = Modifier.weight(1f)) {
                Text("重新建流")
            }
            Button(onClick = onSend, modifier = Modifier.weight(1f)) {
                Text("发送文本")
            }
            Button(onClick = onStop, modifier = Modifier.weight(1f)) {
                Text("打断")
            }
            Button(onClick = onClose, modifier = Modifier.weight(1f)) {
                Text("关流")
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF0F172A))
                .padding(8.dp)
        ) {
            items(logs.asReversed()) { line ->
                Text(line, color = Color(0xFFB6E3FF), fontSize = 11.sp)
            }
        }

        LaunchedEffect(Unit) { onStart() }
    }
}
