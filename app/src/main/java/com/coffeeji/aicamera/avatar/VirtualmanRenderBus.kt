package com.coffeeji.aicamera.avatar

import android.view.View
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 数智人连接阶段 */
enum class VirtualmanStage { IDLE, CONNECTING, READY, ERROR }

/**
 * 发布给前台服务的数智人渲染状态。
 * [view] 是 SDK 的 Virtualman（本身是 View），只在 READY 时非 null；
 * SDK 实例始终由 Activity 侧的 [VirtualmanRenderer] 持有与释放，服务只挂载视图。
 */
data class VirtualmanRenderState(
    val stage: VirtualmanStage = VirtualmanStage.IDLE,
    val view: View? = null,
    val message: String = ""
)

object VirtualmanRenderBus {

    private val _state = MutableStateFlow(VirtualmanRenderState())
    val state: StateFlow<VirtualmanRenderState> = _state.asStateFlow()

    fun publish(state: VirtualmanRenderState) {
        _state.value = state
    }

    fun reset() {
        _state.value = VirtualmanRenderState()
    }
}
