package com.coffeeji.aicamera.pipeline

import android.graphics.Bitmap
import android.graphics.RectF
import com.coffeeji.aicamera.state.DetectedFace
import com.coffeeji.aicamera.state.PipelineStats
import com.coffeeji.aicamera.vision.AttributeAnalyzer
import com.coffeeji.aicamera.vision.FaceDetectorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 编排人脸检测 + 属性推理。
 * 摄像头帧通过 [submitFrame] 进入 CONFLATED 通道(仅保留最新帧，避免积压)，
 * 检测每帧执行，属性推理按 [attrIntervalMs] 节流，结果通过 StateFlow 暴露给 UI。
 */
class DetectionPipeline(
    private val detector: FaceDetectorManager,
    private val analyzer: AttributeAnalyzer,
    private val scope: CoroutineScope
) {
    val frame: StateFlow<Bitmap?> get() = _frame.asStateFlow()
    val detections: StateFlow<List<DetectedFace>> get() = _detections.asStateFlow()
    val stats: StateFlow<PipelineStats> get() = _stats.asStateFlow()

    private val _frame = MutableStateFlow<Bitmap?>(null)
    private val _detections = MutableStateFlow<List<DetectedFace>>(emptyList())
    private val _stats = MutableStateFlow(
        PipelineStats(backend = if (detector.ready) detector.backend else "N/A", modelReady = detector.ready)
    )

    private val input = Channel<Bitmap>(Channel.CONFLATED)
    private val attrIntervalMs = 600L

    private var job: Job? = null
    private var lastAttrTime = 0L
    private var lastFaces: List<DetectedFace> = emptyList()

    private var frameCount = 0
    private var lastFpsStamp = System.currentTimeMillis()

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.Default) {
            for (bmp in input) {
                if (!isActive) break
                process(bmp)
            }
        }
    }

    fun submitFrame(bitmap: Bitmap) {
        input.trySend(bitmap)
    }

    fun stop() {
        job?.cancel()
        job = null
        input.close()
    }

    private fun process(bmp: Bitmap) {
        val now = System.currentTimeMillis()
        val faces = detector.detect(bmp)

        val doAttr = now - lastAttrTime >= attrIntervalMs
        val result = if (doAttr) {
            lastAttrTime = now
            faces.map { f ->
                val crop = cropFace(bmp, f.boundingBox)
                f.copy(attribute = analyzer.analyze(crop))
            }
        } else {
            // 属性推理未到节流周期时，复用上一帧按位置对齐的属性，保持标签稳定
            faces.mapIndexed { i, f ->
                f.copy(attribute = lastFaces.getOrNull(i)?.attribute)
            }
        }
        lastFaces = result

        _detections.value = result
        _frame.value = bmp

        frameCount++
        if (now - lastFpsStamp >= 1000) {
            val fps = (frameCount * 1000f / (now - lastFpsStamp)).toInt()
            frameCount = 0
            lastFpsStamp = now
            _stats.value = _stats.value.copy(
                fps = fps,
                faceCount = result.size,
                backend = if (detector.ready) detector.backend else "N/A",
                modelReady = detector.ready
            )
        } else {
            _stats.value = _stats.value.copy(faceCount = result.size)
        }
    }

    private fun cropFace(bmp: Bitmap, box: RectF): Bitmap {
        val left = box.left.toInt().coerceIn(0, bmp.width - 1)
        val top = box.top.toInt().coerceIn(0, bmp.height - 1)
        val right = box.right.toInt().coerceIn(left + 1, bmp.width)
        val bottom = box.bottom.toInt().coerceIn(top + 1, bmp.height)
        return Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
    }
}
