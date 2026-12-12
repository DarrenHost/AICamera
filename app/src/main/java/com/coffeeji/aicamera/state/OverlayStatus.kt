package com.coffeeji.aicamera.state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 悬浮数字人角标所需的识别摘要。
 * 只承载轻量文本与计数，绝不传递 Bitmap 或人脸列表。
 */
data class OverlayStatus(
    val running: Boolean = false,
    val faceCount: Int = 0,
    val fps: Int = 0,
    val backend: String = "N/A",
    val modelReady: Boolean = false,
    val summaryZh: String = "",
    val summaryEn: String = ""
)

/**
 * 进程内单例状态总线：连接 [com.coffeeji.aicamera.pipeline.RecognitionEngine]
 * 与前台服务持有的悬浮窗。识别由服务驱动，主页面未打开时也会持续发布摘要。
 */
object RecognitionStatusBus {

    private val _status = MutableStateFlow(OverlayStatus())
    val status: StateFlow<OverlayStatus> = _status.asStateFlow()

    /** 由 StateFlow 天然去重，避免每帧摘要相同值触发跨组件刷新 */
    fun publish(value: OverlayStatus) {
        if (_status.value != value) _status.value = value
    }

    /** 服务启动或停止识别时复位，避免浮窗显示过期数据 */
    fun standby() {
        _status.value = OverlayStatus()
    }
}
