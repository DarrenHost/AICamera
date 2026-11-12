package com.coffeeji.aicamera.vision

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import com.coffeeji.aicamera.state.DetectedFace
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker

/**
 * 基于 MediaPipe Tasks Vision 的 FaceLandmarker 封装。
 * 注：官方独立的 FaceDetector 模型(face_detector.task)已下线，
 * 现行可用模型为 face_landmarker.task（输出 478 点人脸关键点）。
 * 这里由关键点外扩得到人脸框，供属性分析使用。
 */
class FaceDetectorManager(
    private val context: Context,
    private val modelAsset: String = "face_landmarker.task"
) {

    var ready = false
        private set
    var backend = "N/A"
        private set

    private var detector: FaceLandmarker? = null

    /** 加载 MediaPipe 模型（须在后台线程调用，避免阻塞启动画面） */
    fun initialize() {
        if (detector != null) return
        try {
            val baseOptionsBuilder = BaseOptions.builder().setModelAssetPath(modelAsset)
            var delegateName = "CPU"
            try {
                baseOptionsBuilder.setDelegate(Delegate.GPU)
                delegateName = "GPU"
            } catch (e: Exception) {
                Log.w(TAG, "MediaPipe GPU delegate 不可用，使用 CPU", e)
            }
            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptionsBuilder.build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(5)
                .setMinFaceDetectionConfidence(0.5f)
                .build()
            detector = FaceLandmarker.createFromOptions(context, options)
            backend = delegateName
            ready = true
        } catch (e: Throwable) {
            // LinkageError 等 Error 也要拦下，检测不可用只应降级为无人脸
            Log.e(TAG, "人脸检测模型加载失败: ${e.javaClass.simpleName}: ${e.message}", e)
            detector = null
            ready = false
        }
    }

    fun detect(bitmap: android.graphics.Bitmap): List<DetectedFace> {
        val det = detector ?: return emptyList()
        val mpImage: MPImage = BitmapImageBuilder(bitmap).build()
        val result = det.detect(mpImage)
        val faces = result.faceLandmarks()
        val out = ArrayList<DetectedFace>(faces.size)
        faces.forEachIndexed { idx, landmarks ->
            if (landmarks.isEmpty()) return@forEachIndexed
            var minX = 1f; var minY = 1f; var maxX = 0f; var maxY = 0f
            val pts = ArrayList<PointF>(landmarks.size)
            for (lm in landmarks) {
                val x = lm.x(); val y = lm.y()
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                pts.add(PointF(x, y))
            }
            // 向外扩展，框住整张脸
            val cx = (minX + maxX) / 2f
            val cy = (minY + maxY) / 2f
            val w = (maxX - minX) * 1.4f
            val h = (maxY - minY) * 1.6f
            minX = (cx - w / 2f).coerceIn(0f, 1f)
            maxX = (cx + w / 2f).coerceIn(0f, 1f)
            minY = (cy - h / 2f).coerceIn(0f, 1f)
            maxY = (cy + h / 2f).coerceIn(0f, 1f)
            val box = RectF(
                minX * bitmap.width, minY * bitmap.height,
                maxX * bitmap.width, maxY * bitmap.height
            )
            out.add(DetectedFace(id = idx, boundingBox = box, landmarks = pts))
        }
        return out
    }

    fun release() {
        detector?.close()
    }
}

private const val TAG = "FaceDetectorManager"
