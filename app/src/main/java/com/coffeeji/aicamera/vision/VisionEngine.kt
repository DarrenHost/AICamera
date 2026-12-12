package com.coffeeji.aicamera.vision

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 初始化的大阶段，供 UI 映射到各自的步骤列表 */
enum class VisionStage { WAITING, MODELS, DETECTOR, DONE, ERROR }

/**
 * 模型与人脸检测器的初始化进度，供悬浮数字人浮框与 Activity 的 Loading 弹窗共用。
 * 进度 0..1 只覆盖「模型加载 + 检测器初始化」这两段耗时过程。
 */
data class VisionInitState(
    val stage: VisionStage = VisionStage.WAITING,
    val phase: String = "等待初始化",
    val progress: Float = 0f,
    val detail: String = "正在准备…",
    val done: Boolean = false,
    val error: String? = null,
    val loadedModels: Int = 0,
    val totalModels: Int = 0,
    val detectorReady: Boolean = false,
    val backend: String = "N/A"
) {
    val percent: Int get() = (progress.coerceIn(0f, 1f) * 100).toInt()
}

/**
 * 进程级视觉引擎：4 个 tflite 模型与 MediaPipe 检测器只加载一次。
 *
 * 耗时的初始化由 [com.coffeeji.aicamera.overlay.FloatingAvatarService] 在开机时触发，
 * Activity 的 CameraViewModel 复用同一组实例，因此不会重复加载模型、也不会互相释放。
 * 引擎使用独立于 Service 的协程作用域，服务被系统重建时不会中断正在进行的加载。
 */
object VisionEngine {

    /** 模型加载占总进度的权重，其余为 MediaPipe 检测器 */
    private const val MODEL_WEIGHT = 0.8f

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(VisionInitState())
    val state: StateFlow<VisionInitState> = _state.asStateFlow()

    @Volatile private var analyzerRef: AttributeAnalyzer? = null
    @Volatile private var detectorRef: FaceDetectorManager? = null
    @Volatile private var initJob: Job? = null

    @Synchronized
    fun analyzer(context: Context): AttributeAnalyzer =
        analyzerRef ?: AttributeAnalyzer(context.applicationContext).also { analyzerRef = it }

    @Synchronized
    fun detector(context: Context): FaceDetectorManager =
        detectorRef ?: FaceDetectorManager(context.applicationContext).also { detectorRef = it }

    /** 幂等：开机服务、服务重启、Activity 兜底触发都只会加载一次 */
    @Synchronized
    fun startInitialization(context: Context) {
        if (_state.value.done || initJob?.isActive == true) return
        val app = context.applicationContext
        val a = analyzer(app)
        val d = detector(app)
        initJob = scope.launch {
            try {
                _state.value = VisionInitState(
                    stage = VisionStage.MODELS,
                    phase = "加载属性识别模型",
                    detail = "准备加载 ${a.totalModelCount} 个模型",
                    totalModels = a.totalModelCount
                )
                a.initialize { loaded, total, name ->
                    _state.value = VisionInitState(
                        stage = VisionStage.MODELS,
                        phase = "加载属性识别模型",
                        progress = MODEL_WEIGHT * loaded / total,
                        detail = "$loaded / $total · $name",
                        loadedModels = loaded,
                        totalModels = total
                    )
                }
                _state.value = _state.value.copy(
                    stage = VisionStage.DETECTOR,
                    phase = "初始化人脸检测引擎",
                    progress = MODEL_WEIGHT,
                    detail = "初始化 MediaPipe 人脸检测",
                    loadedModels = a.loadedModelCount,
                    totalModels = a.totalModelCount
                )
                d.initialize()
                _state.value = VisionInitState(
                    stage = VisionStage.DONE,
                    phase = "准备就绪",
                    progress = 1f,
                    detail = if (d.ready) "人脸检测已就绪（${d.backend}）" else "人脸检测不可用，将跳过检测",
                    done = true,
                    loadedModels = a.loadedModelCount,
                    totalModels = a.totalModelCount,
                    detectorReady = d.ready,
                    backend = if (d.ready) d.backend else "N/A"
                )
            } catch (e: Throwable) {
                // 单个模型 / 检测器内部已降级，这里兜住意外异常避免进度永远停在中间
                _state.value = _state.value.copy(
                    stage = VisionStage.ERROR,
                    phase = "初始化异常",
                    detail = e.javaClass.simpleName + ": " + e.message,
                    done = true,
                    error = e.message
                )
            }
        }
    }
}
