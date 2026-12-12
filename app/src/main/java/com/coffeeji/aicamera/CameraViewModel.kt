package com.coffeeji.aicamera

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.coffeeji.aicamera.overlay.FloatingAvatarService
import com.coffeeji.aicamera.pipeline.CameraStage
import com.coffeeji.aicamera.pipeline.CameraState
import com.coffeeji.aicamera.pipeline.RecognitionEngine
import com.coffeeji.aicamera.state.AttributeI18n
import com.coffeeji.aicamera.state.DetectedFace
import com.coffeeji.aicamera.state.FaceAttribute
import com.coffeeji.aicamera.state.LoadPhase
import com.coffeeji.aicamera.state.LoadingState
import com.coffeeji.aicamera.state.PipelineStats
import com.coffeeji.aicamera.state.RecognitionRecord
import com.coffeeji.aicamera.vision.VisionEngine
import com.coffeeji.aicamera.vision.VisionStage
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class CameraViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext = app.applicationContext

    // 摄像头与检测流水线由前台服务启动、由进程级 RecognitionEngine 持有。
    // 页面只订阅共享状态：关闭 Activity 不中断识别，也不会与服务的相机绑定互相抢占。
    val frame: StateFlow<Bitmap?> = RecognitionEngine.frame
    val detections: StateFlow<List<DetectedFace>> = RecognitionEngine.detections
    val stats: StateFlow<PipelineStats> = RecognitionEngine.stats
    val cameraState: StateFlow<CameraState> = RecognitionEngine.camera

    private val _loading = MutableStateFlow(LoadingState())
    val loading: StateFlow<LoadingState> = _loading.asStateFlow()

    private val _recognitionLog = MutableStateFlow<List<RecognitionRecord>>(emptyList())
    val recognitionLog: StateFlow<List<RecognitionRecord>> = _recognitionLog.asStateFlow()

    init {
        // 兜底：正常由前台服务开机触发；服务被系统限制未启动时这里补一次（幂等）
        VisionEngine.startInitialization(appContext)
        FloatingAvatarService.ensureRunning(appContext)
        viewModelScope.launch { runStartup() }
        viewModelScope.launch { observeRecognitions() }
        // 相机绑定慢于弹窗超时时，连接成功后自动收起错误提示，无需用户手动关闭
        viewModelScope.launch {
            RecognitionEngine.camera.collect { state ->
                if (state.stage == CameraStage.RUNNING &&
                    _loading.value.error != null &&
                    _loading.value.phase == LoadPhase.CAMERA
                ) {
                    _loading.value = _loading.value.copy(error = null, visible = false)
                }
            }
        }
    }

    /**
     * 收集识别结果并写入滚动日志。
     * 属性推理按 600ms 节流，但 detections 每帧都会发出，故在此按内容去重：
     * 结果变化立即记录，结果不变时最多每 [HEARTBEAT_MS] 记录一次，避免刷屏。
     */
    private suspend fun observeRecognitions() {
        val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        var lastKey = ""
        var lastAt = 0L
        var sequence = 0L

        detections.collect { faces ->
            if (faces.isEmpty()) return@collect
            val attr: FaceAttribute = faces
                .mapNotNull { it.attribute }
                .firstOrNull { AttributeI18n.hasResult(it) } ?: return@collect

            val zh = AttributeI18n.describeZh(attr)
            val en = AttributeI18n.describeEn(attr)
            val key = "$zh|$en|${faces.size}"
            val now = System.currentTimeMillis()
            if (key == lastKey && now - lastAt < HEARTBEAT_MS) return@collect

            lastKey = key
            lastAt = now
            sequence++
            val record = RecognitionRecord(
                id = sequence,
                time = timeFormat.format(now),
                faceCount = faces.size,
                zh = zh,
                en = en,
                confidence = attr.confidence
            )
            _recognitionLog.value = (_recognitionLog.value + record).takeLast(MAX_LOG_RECORDS)
        }
    }

    /** 由 CameraScreen 在权限状态变化时通知；授权后让服务立即重试摄像头绑定 */
    fun onPermissionChanged(granted: Boolean) {
        if (granted) retryCamera()
    }

    /** 摄像头连接失败或权限补齐后重新拉起服务（幂等），不会重新加载模型 */
    fun retryCamera() {
        FloatingAvatarService.ensureRunning(appContext)
    }

    /** 出错时用户手动关闭弹窗 */
    fun dismissLoading() {
        _loading.value = _loading.value.copy(visible = false)
    }

    private suspend fun runStartup() {
        // 阶段 1/2：模型与检测器由前台服务加载，页面只订阅进度并等待完成
        update(phase = LoadPhase.MODELS, progress = 0f, detail = "服务正在加载识别模型")
        val initState = VisionEngine.state
            .onEach { state ->
                val phase = when (state.stage) {
                    VisionStage.DETECTOR, VisionStage.DONE, VisionStage.ERROR -> LoadPhase.DETECTOR
                    else -> LoadPhase.MODELS
                }
                update(
                    phase = phase,
                    progress = state.progress.coerceIn(0f, 1f) * DETECTOR_END,
                    detail = state.detail
                )
            }
            .first { it.done }
        if (initState.error != null) {
            fail(LoadPhase.DETECTOR, "识别模型初始化异常：${initState.error}")
            return
        }
        update(phase = LoadPhase.CAMERA, progress = DETECTOR_END, detail = "服务正在连接摄像头")

        // 阶段 3：摄像头同样由服务独占；若上次绑定失败，先触发一次重试再等待结果
        if (RecognitionEngine.camera.value.stage == CameraStage.FAILED) retryCamera()
        val cameraResult = withTimeoutOrNull(CAMERA_TIMEOUT_MS) {
            RecognitionEngine.camera
                .onEach { state ->
                    update(phase = LoadPhase.CAMERA, progress = CAMERA_HALF, detail = cameraDetail(state))
                }
                .first { it.stage == CameraStage.RUNNING || it.stage == CameraStage.FAILED }
        }
        if (cameraResult?.stage != CameraStage.RUNNING) {
            fail(LoadPhase.CAMERA, cameraFailureMessage(cameraResult))
            return
        }
        update(phase = LoadPhase.CAMERA, progress = CAMERA_END, detail = "摄像头已连接")

        // 阶段 4：等待首帧画面（页面未打开时服务已在处理帧，这里通常立即返回）
        update(phase = LoadPhase.FIRST_FRAME, progress = CAMERA_END, detail = "等待首帧画面")
        val gotFrame = withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) { frame.first { it != null } }
        if (gotFrame == null) {
            fail(LoadPhase.FIRST_FRAME, "未收到摄像头画面，请检查摄像头是否可用")
            return
        }
        update(phase = LoadPhase.FIRST_FRAME, progress = FRAME_END, detail = "首帧画面已到达")

        // 阶段 5：识别流水线已在服务侧随首帧运行
        update(phase = LoadPhase.RECOGNITION, progress = RECOGNITION_START, detail = "属性推理流水线运行中")
        delay(450)
        update(phase = LoadPhase.DONE, progress = 1f, detail = "识别已就绪")

        // 模型部分缺失属可降级情况，提示后由用户手动关闭；否则自动收起
        val degraded = !initState.detectorReady || initState.loadedModels == 0
        if (degraded) {
            _loading.value = _loading.value.copy(
                error = "部分模型未能加载：人脸检测=${initState.detectorReady}，属性模型 ${initState.loadedModels}/${initState.totalModels}；应用仍可使用，但识别不可用。"
            )
        } else {
            delay(500)
            _loading.value = _loading.value.copy(visible = false)
        }
    }

    private fun cameraDetail(state: CameraState): String = when (state.stage) {
        CameraStage.RUNNING -> "摄像头已连接"
        CameraStage.FAILED -> "摄像头连接失败"
        CameraStage.BINDING -> "正在连接摄像头"
        CameraStage.WAITING_PERMISSION -> "等待摄像头权限"
        CameraStage.IDLE -> state.message.ifBlank { "等待识别模型加载完成" }
    }

    private fun cameraFailureMessage(state: CameraState?): String = when {
        state == null -> "摄像头连接超时，请检查 USB 摄像头连接"
        state.message.isNotBlank() -> state.message
        else -> "摄像头连接失败，请检查 USB 摄像头连接"
    }

    private fun update(phase: LoadPhase, progress: Float, detail: String) {
        _loading.value = _loading.value.copy(phase = phase, progress = progress, detail = detail)
    }

    private fun fail(phase: LoadPhase, message: String) {
        _loading.value = _loading.value.copy(
            phase = phase,
            progress = when (phase) {
                LoadPhase.CAMERA -> CAMERA_END
                LoadPhase.FIRST_FRAME -> FRAME_END
                else -> _loading.value.progress
            },
            detail = "启动未完成",
            error = message
        )
    }

    override fun onCleared() {
        super.onCleared()
        // 摄像头、流水线与模型由服务 / 进程级引擎持有，页面关闭不释放，识别继续执行
    }

    private companion object {
        const val DETECTOR_END = 0.70f
        const val CAMERA_HALF = 0.76f
        const val CAMERA_END = 0.85f
        const val FRAME_END = 0.93f
        const val RECOGNITION_START = 0.96f
        const val CAMERA_TIMEOUT_MS = 20_000L
        const val FIRST_FRAME_TIMEOUT_MS = 15_000L
        const val HEARTBEAT_MS = 3_000L
        const val MAX_LOG_RECORDS = 40
    }
}
