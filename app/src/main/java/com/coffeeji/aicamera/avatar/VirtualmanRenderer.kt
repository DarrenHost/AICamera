package com.coffeeji.aicamera.avatar

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.gson.Gson
import com.tencent.virtualman.Virtualman
import com.tencent.virtualman.VirtualmanParams
import com.tencent.virtualman.data.AssetVirtualmanParams
import com.tencent.virtualman.data.ExtraInfo
import com.tencent.virtualman.data.ResponseData
import com.tencent.virtualman.data.SendTextParams
import com.tencent.virtualman.data.VirtualmanProjectParams
import com.tencent.virtualman.net.WsListener
import okhttp3.Response
import okhttp3.WebSocket

/**
 * 腾讯云数智人（云渲染）封装：由首页 Activity 创建并持有 SDK 实例，
 * 通过 [VirtualmanRenderBus] 把渲染 View 与连接状态发布给前台服务的悬浮窗。
 *
 * 生命周期：onResume → [start]；关闭页面 / onDestroy → [close]（幂等）。
 * SDK 官方约定在 Activity onDestroy 时调用 close，否则会占用后台资源。
 */
object VirtualmanRenderer {

    private const val TAG = "VirtualmanRenderer"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val gson = Gson()

    @Volatile private var virtualman: Virtualman? = null
    @Volatile private var initialized = false

    /** 用 Activity 构造 Virtualman 并建流；已建流时重复调用直接忽略 */
    @JvmStatic
    fun start(activity: Activity, config: VirtualmanConfig) {
        runOnMain {
            if (virtualman != null) {
                Log.i(TAG, "Virtualman already started, skip repeated start")
                return@runOnMain
            }
            if (!config.canBuildStream) {
                publishError("数智人配置未填写：请在 assets/virtualman_config.json 填入 appkey/accessToken 与 projectId 或 assetKey")
                return@runOnMain
            }
            closeInternal()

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

            val instance = Virtualman(activity)
            virtualman = instance
            publish(VirtualmanRenderState(VirtualmanStage.CONNECTING, message = "正在连接云渲染数智人"))

            try {
                instance.init(params, { result ->
                    val ok = result?.toString().orEmpty().startsWith("success")
                    Log.i(TAG, "init result: $result")
                    runOnMain {
                        if (!ok) {
                            if (virtualman === instance) {
                                virtualman = null
                                initialized = false
                                closeInstance(instance)
                            }
                            publishError("数智人建流失败：$result")
                            return@runOnMain
                        }
                        if (virtualman !== instance) return@runOnMain
                        initialized = true
                        publish(VirtualmanRenderState(VirtualmanStage.READY, instance, "数智人已就绪"))
                        if (config.greeting.isNotBlank()) sendText(config.greeting)
                    }
                }, object : WsListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        super.onMessage(webSocket, text)
                        handleWebSocketMessage(text)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        super.onFailure(webSocket, t, response)
                        Log.e(TAG, "WebSocket error: ${t.message}")
                    }
                })
                instance.setTRTCListener(object : com.tencent.virtualman.TRTCListener {
                    override fun onRecvSEIMsg(userId: String?, data: ByteArray?) {}
                    override fun onFirstVideoFrame(userId: String?, streamType: Int, width: Int, height: Int) {
                        Log.i(TAG, "首帧数智人视频: ${width}x$height")
                    }
                    override fun onError(errCode: Int, errMsg: String?, extraInfo: android.os.Bundle?) {
                        Log.e(TAG, "TRTC error: $errCode $errMsg")
                    }
                    override fun onConnectionLost() {
                        runOnMain {
                            if (virtualman != null) {
                                publish(VirtualmanRenderState(VirtualmanStage.CONNECTING, virtualman, "TRTC 连接断开，正在重连"))
                            }
                        }
                    }
                    override fun onTryToReconnect() {}
                    override fun onConnectionRecovery() {
                        runOnMain {
                            if (virtualman != null) {
                                publish(VirtualmanRenderState(VirtualmanStage.READY, virtualman, "数智人连接已恢复"))
                            }
                        }
                    }
                    override fun onNetworkQuality(
                        localQuality: com.tencent.trtc.TRTCCloudDef.TRTCQuality,
                        remoteQuality: ArrayList<com.tencent.trtc.TRTCCloudDef.TRTCQuality>?
                    ) {}
                    override fun onStatistics(statistics: com.tencent.trtc.TRTCStatistics?) {}
                })
            } catch (e: Exception) {
                val instance = virtualman
                virtualman = null
                initialized = false
                closeInstance(instance)
                Log.e(TAG, "init failed: ${e.message}", e)
                publishError("数智人初始化异常：${e.message}")
            }
        }
    }

    /** 发送文本驱动（官方 sendText，需已建流） */
    fun sendText(text: String) {
        val instance = virtualman
        if (!initialized || instance == null || text.isBlank()) return
        runOnMain {
            val current = virtualman
            if (!initialized || current !== instance) return@runOnMain
            try {
                val ok = instance.sendText(SendTextParams(text))
                if (ok != true) Log.w(TAG, "sendText failed")
            } catch (e: Exception) {
                Log.w(TAG, "sendText error: ${e.message}")
            }
        }
    }

    /** 打断当前播报 */
    fun stop() {
        runOnMain {
            try {
                virtualman?.stop()
            } catch (e: Exception) {
                Log.w(TAG, "stop error: ${e.message}")
            }
        }
    }

    /** 关闭数智人流并让浮窗回退自绘机器人；可在任意线程调用，幂等 */
    fun close() {
        runOnMain { closeInternal() }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun closeInternal() {
        val instance = virtualman
        virtualman = null
        initialized = false
        closeInstance(instance)
        VirtualmanRenderBus.reset()
    }

    private fun closeInstance(instance: Virtualman?) {
        if (instance == null) return
        try {
            instance.close()
            Log.i(TAG, "Virtualman closed")
        } catch (e: Exception) {
            Log.w(TAG, "close error: ${e.message}")
        }
    }

    private fun handleWebSocketMessage(text: String) {
        try {
            val data = gson.fromJson(text, ResponseData::class.java)
            val code = data?.Payload?.ErrorCode
            if (code != null && code != 0) {
                val msg = data.Payload?.ErrorMsg ?: data.Payload?.ErrorMessage ?: "未知错误"
                Log.e(TAG, "业务错误: [$code] $msg")
                runOnMain { publishError("数智人错误：[$code] $msg") }
            }
        } catch (e: Exception) {
            Log.d(TAG, "ws message: ${text.take(120)}")
        }
    }

    private fun publish(state: VirtualmanRenderState) {
        VirtualmanRenderBus.publish(state)
    }

    private fun publishError(message: String) {
        initialized = false
        VirtualmanRenderBus.publish(VirtualmanRenderState(VirtualmanStage.ERROR, message = message))
    }
}
