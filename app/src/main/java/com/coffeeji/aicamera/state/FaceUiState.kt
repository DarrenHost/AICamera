package com.coffeeji.aicamera.state

import android.graphics.PointF
import android.graphics.RectF

/** 单张人脸的属性识别结果 */
data class FaceAttribute(
    val ageRange: String = "N/A",
    val gender: String = "N/A",
    val emotion: String = "N/A",
    val mask: String = "N/A",
    val confidence: Float = 0f
)

/**
 * 一帧中检测到的人脸。
 * @param boundingBox 人脸框，坐标基于分析帧 Bitmap 的像素尺寸
 * @param landmarks   关键点，归一化坐标(0..1)，相对原图尺寸
 */
data class DetectedFace(
    val id: Int,
    val boundingBox: RectF,
    val landmarks: List<PointF> = emptyList(),
    val attribute: FaceAttribute? = null
)

/** 流水线运行统计，用于界面展示 */
data class PipelineStats(
    val fps: Int = 0,
    val backend: String = "CPU",
    val faceCount: Int = 0,
    val modelReady: Boolean = true
)
