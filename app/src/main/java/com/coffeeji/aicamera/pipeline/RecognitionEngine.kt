package com.coffeeji.aicamera.pipeline

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.Log
import androidx.core.content.ContextCompat
import com.coffeeji.aicamera.camera.CameraFrameSource
import com.coffeeji.aicamera.state.AttributeI18n
import com.coffeeji.aicamera.state.DetectedFace
import com.coffeeji.aicamera.state.OverlayStatus
import com.coffeeji.aicamera.state.PipelineStats
import com.coffeeji.aicamera.state.RecognitionStatusBus
import com.coffeeji.aicamera.vision.VisionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/** 服务侧摄像头状态；首页只观察，不自行绑定相机 */
enum class CameraStage { IDLE, WAITING_PERMISSION, BINDING, RUNNING, FAILED }

data class CameraState(
    val stage: CameraStage = CameraStage.IDLE,
    val message: String = ""
)

/**
 * 进程级识别引擎：摄像头帧源、检测流水线与浮窗摘要都由前台服务驱动。
 *
 * 模型加载完成（[VisionEngine.state] done）后由
 * [com.coffeeji.aicamera.overlay.FloatingAvatarService] 调用 [start]，
 * 此后即使 MainActivity 关闭，摄像头仍持续出帧、属性识别仍持续运行，
 * 悬浮数字人角标也会继续更新。Activity 只订阅这里暴露的 StateFlow。
 */
object RecognitionEngine {

    private const val TAG = "RecognitionEngine"
    private const val OVERLAY_SAMPLE_MS = 500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _frame = MutableStateFlow<Bitmap?>(null)
    val frame: StateFlow<Bitmap?> = _frame.asStateFlow()
    private val _detections = MutableStateFlow<List<DetectedFace>>(emptyList())
    val detections: StateFlow<List<DetectedFace>> = _detections.asStateFlow()
    private val _stats = MutableStateFlow(PipelineStats())
    val stats: StateFlow<PipelineStats> = _stats.asStateFlow()

    private val _camera = MutableStateFlow(CameraState())
    val camera: StateFlow<CameraState> = _camera.asStateFlow()

    @Volatile private var pipeline: DetectionPipeline? = null
    @Volatile private var cameraSource: CameraFrameSource? = null
    private var wired = false

    /**
     * 幂等启动：模型未就绪或权限缺失时只更新状态，之后由服务/页面再次调用即可重试。
     * 不阻塞调用线程，CameraX 绑定会切到主线程执行。
     */
    @Synchronized
    fun start(context: Context) {
        val app = context.applicationContext
        val p = ensurePipeline(app)

        if (!VisionEngine.state.value.done) {
            _camera.value = CameraState(CameraStage.IDLE, "等待识别模型加载完成")
            return
        }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _camera.value = CameraState(CameraStage.WAITING_PERMISSION, "等待摄像头权限")
            return
        }

        val existing = cameraSource
        if (existing != null && _camera.value.stage != CameraStage.FAILED) return
        existing?.stop()

        _camera.value = CameraState(CameraStage.BINDING, "正在连接摄像头")
        val source = CameraFrameSource(
            context = app,
            onFrame = { bmp -> p.submitFrame(bmp) },
            onCameraBound = { ok, message -> onCameraBound(ok, message) }
        )
        cameraSource = source
        Log.i(TAG, "Starting camera after model initialization")
        source.start()
    }

    /** 服务销毁时释放相机；模型与流水线保留，服务重建后可直接复用 */
    @Synchronized
    fun stopCamera() {
        cameraSource?.stop()
        cameraSource = null
        _camera.value = CameraState()
        _frame.value = null
        _detections.value = emptyList()
        _stats.value = PipelineStats()
        RecognitionStatusBus.standby()
    }

    private fun ensurePipeline(app: Context): DetectionPipeline {
        pipeline?.let { return it }
        val p = DetectionPipeline(
            VisionEngine.detector(app),
            VisionEngine.analyzer(app),
            scope
        ).also { pipeline = it }
        p.start()
        if (!wired) {
            wired = true
            scope.launch { p.frame.collect { _frame.value = it } }
            scope.launch { p.detections.collect { _detections.value = it } }
            scope.launch { p.stats.collect { _stats.value = it } }
            scope.launch { publishOverlayStatus() }
        }
        return p
    }

    private fun onCameraBound(success: Boolean, message: String) {
        _camera.value = if (success) {
            CameraState(CameraStage.RUNNING)
        } else {
            CameraState(CameraStage.FAILED, message)
        }
        if (!success) {
            Log.w(TAG, "Camera unavailable: $message")
            cameraSource?.stop()
            cameraSource = null
        }
    }

    /** 首页关闭后仍要把识别摘要推给悬浮窗，故发布逻辑放在进程级引擎而非 ViewModel */
    @OptIn(FlowPreview::class)
    private suspend fun publishOverlayStatus() {
        combine(_frame, _stats, _detections) { currentFrame, s, faces ->
            val attr = faces.mapNotNull { it.attribute }
                .firstOrNull { AttributeI18n.hasResult(it) }
            OverlayStatus(
                running = currentFrame != null,
                faceCount = faces.size,
                fps = s.fps,
                backend = s.backend,
                modelReady = s.modelReady,
                summaryZh = attr?.let { AttributeI18n.describeZh(it) } ?: "",
                summaryEn = attr?.let { AttributeI18n.describeEn(it) } ?: ""
            )
        }
            .sample(OVERLAY_SAMPLE_MS)
            .collect { RecognitionStatusBus.publish(it) }
    }
}
