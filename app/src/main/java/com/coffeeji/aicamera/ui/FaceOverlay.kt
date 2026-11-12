package com.coffeeji.aicamera.ui

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.coffeeji.aicamera.state.DetectedFace
import kotlinx.coroutines.flow.StateFlow

private val NEON = AndroidColor.parseColor("#00E5FF")

/**
 * 在 Compose Canvas 上绘制摄像头帧(等比 contain 缩放)与人脸框/属性标签。
 * 帧与检测框使用同一缩放/偏移，保证像素级对齐。
 */
@Composable
fun FaceOverlayCanvas(
    frameFlow: StateFlow<android.graphics.Bitmap?>,
    detectionsFlow: StateFlow<List<DetectedFace>>,
    modifier: Modifier = Modifier
) {
    val frame by frameFlow.collectAsState(initial = null)
    val detections by detectionsFlow.collectAsState(initial = emptyList())

    Canvas(modifier.fillMaxSize()) {
        val canvasW = size.width
        val canvasH = size.height
        val bmp = frame ?: return@Canvas

        val scale = minOf(canvasW / bmp.width, canvasH / bmp.height)
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        val offsetX = (canvasW - drawW) / 2f
        val offsetY = (canvasH - drawH) / 2f

        drawImage(
            bmp.asImageBitmap(),
            dstOffset = IntOffset(offsetX.toInt(), offsetY.toInt()),
            dstSize = IntSize(drawW.toInt(), drawH.toInt())
        )

        val native = drawContext.canvas.nativeCanvas
        for (face in detections) {
            val box = face.boundingBox
            val left = offsetX + box.left * scale
            val top = offsetY + box.top * scale
            val right = offsetX + box.right * scale
            val bottom = offsetY + box.bottom * scale
            drawFace(native, left, top, right, bottom, face)
        }
    }
}

private fun drawFace(
    native: AndroidCanvas,
    left: Float, top: Float, right: Float, bottom: Float,
    face: DetectedFace
) {
    val rect = RectF(left, top, right, bottom)
    val boxH = bottom - top

    // 外发光
    val glow = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = boxH * 0.12f
        color = NEON
        alpha = 60
        setShadowLayer(18f, 0f, 0f, NEON)
    }
    native.drawRoundRect(rect, 12f, 12f, glow)

    // 亮线框
    val line = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = NEON
    }
    native.drawRoundRect(rect, 12f, 12f, line)

    // 四角装饰
    val corner = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = NEON
    }
    val len = boxH * 0.28f
    native.drawLine(left, top, left + len, top, corner)
    native.drawLine(left, top, left, top + len, corner)
    native.drawLine(right, top, right - len, top, corner)
    native.drawLine(right, top, right, top + len, corner)
    native.drawLine(left, bottom, left + len, bottom, corner)
    native.drawLine(left, bottom, left, bottom - len, corner)
    native.drawLine(right, bottom, right - len, bottom, corner)
    native.drawLine(right, bottom, right, bottom - len, corner)

    // 标签
    val attr = face.attribute
    val label = buildString {
        if (attr != null) {
            append(sexIcon(attr.gender)).append(' ').append(attr.ageRange).append("  ")
            append(attr.emotion).append("  ")
            append(maskLabel(attr.mask))
        } else {
            append("detecting…")
        }
    }
    val textSize = (boxH * 0.16f).coerceAtLeast(12f)
    val textPaint = Paint().apply {
        isAntiAlias = true
        this.textSize = textSize
        color = NEON
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val padX = textSize * 0.5f
    val textW = textPaint.measureText(label)
    val labelH = textSize * 1.5f
    val labelY = if (top - labelH - 6f > 0) top - labelH - 6f else bottom + 6f

    val bg = Paint().apply {
        color = AndroidColor.parseColor("#0A0E14")
        alpha = 200
    }
    native.drawRoundRect(
        RectF(left - 2f, labelY, left + textW + padX * 2f + 2f, labelY + labelH),
        8f, 8f, bg
    )
    native.drawText(label, left + padX, labelY + labelH * 0.72f, textPaint)
}

private fun sexIcon(gender: String): String = when (gender) {
    "Male" -> "♂"
    "Female" -> "♀"
    else -> "?"
}

/** 与 AttributeAnalyzer 的 maskSpec 输出保持一致 */
private fun maskLabel(mask: String): String = when (mask) {
    "WithMask" -> "✔Mask"
    "WithoutMask" -> "✘NoMask"
    else -> mask
}
