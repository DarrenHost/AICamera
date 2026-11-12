package com.coffeeji.aicamera

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.coffeeji.aicamera.pipeline.DetectionPipeline
import com.coffeeji.aicamera.state.DetectedFace
import com.coffeeji.aicamera.state.AttributeI18n
import com.coffeeji.aicamera.state.FaceAttribute
import com.coffeeji.aicamera.state.LoadPhase
import com.coffeeji.aicamera.state.LoadingState
import com.coffeeji.aicamera.state.PipelineStats
import com.coffeeji.aicamera.state.RecognitionRecord
import com.coffeeji.aicamera.vision.AttributeAnalyzer
import com.coffeeji.aicamera.vision.FaceDetectorManager
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class CameraViewModel(app: Application) : AndroidViewModel(app) {

    private val detector = FaceDetectorManager(app.applicationContext)
    private val analyzer = AttributeAnalyzer(app.applicationContext)
    private val pipeline = DetectionPipeline(detector, analyzer, viewModelScope)

    val frame: StateFlow<Bitmap?> = pipeline.frame
    val detections: StateFlow<List<DetectedFace>> = pipeline.detections
    val stats: StateFlow<PipelineStats> = pipeline.stats

    private val _loading = MutableStateFlow(LoadingState())
    val loading: StateFlow<LoadingState> = _loading.asStateFlow()

    private val permissionGranted = MutableStateFlow(false)
    private val cameraBound = MutableStateFlow<Boolean?>(null)
    private var cameraMessage = ""

    private val _recognitionLog = MutableStateFlow<List<RecognitionRecord>>(emptyList())
    val recognitionLog: StateFlow<List<RecognitionRecord>> = _recognitionLog.asStateFlow()

    init {
        pipeline.start()
        viewModelScope.launch { runStartup() }
        viewModelScope.launch { observeRecognitions() }
    }

    /**
     * 收集识别结果并写入滚动日志。
     * 属性推理本身按 600ms 节流，但 detections 每帧都会发出，故在此按内容去重：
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

    /** 由 CameraScreen 在权限状态变化时通知 */
    fun onPermissionChanged(granted: Boolean) {
        permissionGranted.value = granted
    }

    /** 由 CameraFrameGrabber 在绑定成功/全部失败时通知 */
    fun onCameraBound(success: Boolean, message: String = "") {
        cameraMessage = message
        cameraBound.value = success
    }

    /** 出错时用户手动关闭弹窗 */
    fun dismissLoading() {
        _loading.value = _loading.value.copy(visible = false)
    }

    private suspend fun runStartup() {
        // 阶段 1：逐个加载 4 个属性模型（后台线程，不阻塞启动画面）
        update(phase = LoadPhase.MODELS, progress = 0f, detail = "准备加载属性识别模型")
        withContext(Dispatchers.Default) {
            analyzer.initialize { loaded, total, name ->
                update(progress = MODEL_END * loaded / total, detail = "$loaded / $total  ·  $name")
            }
            // 阶段 2：MediaPipe 人脸检测器
            update(phase = LoadPhase.DETECTOR, progress = MODEL_END, detail = "初始化 MediaPipe 人脸检测")
            detector.initialize()
        }
        update(
            phase = LoadPhase.DETECTOR,
            progress = DETECTOR_END,
            detail = if (detector.ready) "人脸检测已就绪（${detector.backend}）" else "人脸检测不可用，将跳过检测"
        )

        // 阶段 3：等待权限与摄像头绑定
        update(phase = LoadPhase.CAMERA, progress = DETECTOR_END, detail = "等待摄像头权限")
        permissionGranted.first { it }
        update(progress = CAMERA_HALF, detail = "正在连接摄像头")
        val cameraOk = withTimeoutOrNull(CAMERA_TIMEOUT_MS) {
            cameraBound.first { it != null } == true
        }
        if (cameraOk != true) {
            fail(
                LoadPhase.CAMERA,
                if (cameraOk == null) "摄像头连接超时，请检查 USB 摄像头连接" else "摄像头连接失败：$cameraMessage"
            )
            return
        }
        update(phase = LoadPhase.CAMERA, progress = CAMERA_END, detail = "摄像头已连接")

        // 阶段 4：等待首帧画面
        update(phase = LoadPhase.FIRST_FRAME, progress = CAMERA_END, detail = "等待首帧画面")
        val gotFrame = withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) {
            frame.first { it != null }
        }
        if (gotFrame == null) {
            fail(LoadPhase.FIRST_FRAME, "未收到摄像头画面，请检查摄像头是否可用")
            return
        }
        update(phase = LoadPhase.FIRST_FRAME, progress = FRAME_END, detail = "首帧画面已到达")

        // 阶段 5：识别流水线已随首帧开始运行
        update(phase = LoadPhase.RECOGNITION, progress = RECOGNITION_START, detail = "属性推理流水线运行中")
        delay(450)
        update(phase = LoadPhase.DONE, progress = 1f, detail = "识别已就绪")

        // 模型部分缺失属可降级情况，提示后由用户手动关闭；否则自动收起
        val degraded = !detector.ready || analyzer.loadedModelCount == 0
        if (degraded) {
            _loading.value = _loading.value.copy(
                error = "部分模型未能加载：人脸检测=${detector.ready}，属性模型 ${analyzer.loadedModelCount}/${analyzer.totalModelCount}；应用仍可使用，但识别不可用。"
            )
        } else {
            delay(500)
            _loading.value = _loading.value.copy(visible = false)
        }
    }

    private fun update(progress: Float, detail: String) {
        _loading.value = _loading.value.copy(progress = progress, detail = detail)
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

    fun submitFrame(bitmap: Bitmap) {
        pipeline.submitFrame(bitmap)
    }

    override fun onCleared() {
        super.onCleared()
        pipeline.stop()
        analyzer.release()
        detector.release()
    }

    private companion object {
        const val MODEL_END = 0.55f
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
