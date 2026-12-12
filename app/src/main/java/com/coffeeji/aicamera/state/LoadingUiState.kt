package com.coffeeji.aicamera.state

/** 启动加载阶段；声明顺序即弹窗中步骤的展示顺序 */
enum class LoadPhase(val label: String) {
    MODELS("加载属性识别模型"),
    DETECTOR("初始化人脸检测引擎"),
    CAMERA("连接摄像头"),
    FIRST_FRAME("接收首帧画面"),
    RECOGNITION("启动识别流水线"),
    DONE("准备就绪")
}

/**
 * 启动加载状态。
 * @param progress 总进度 0..1（各阶段按权重分配区间）
 * @param detail   当前阶段的具体说明，例如 "2 / 3 个模型"
 * @param error    非致命错误信息；有值时弹窗允许手动关闭
 */
data class LoadingState(
    val visible: Boolean = true,
    val phase: LoadPhase = LoadPhase.MODELS,
    val progress: Float = 0f,
    val detail: String = "正在准备…",
    val error: String? = null
) {
    val percent: Int get() = (progress.coerceIn(0f, 1f) * 100).toInt()
}
