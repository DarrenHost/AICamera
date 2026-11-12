package com.coffeeji.aicamera.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * 通过 CameraX ImageAnalysis 抓取 USB UVC 摄像头帧(开发板 Camera2 直连)。
 * 仅绑定 ImageAnalysis，把每帧转为 Bitmap 后回调给流水线；实际预览由 Compose Canvas 绘制，
 * 以保证人脸框坐标与画面像素严格对齐。
 *
 * 开发板/外接摄像头常不上报 LENS_FACING_BACK，因此不能写死 DEFAULT_BACK_CAMERA：
 * 这里按 EXTERNAL -> BACK -> FRONT -> 其它 的顺序枚举设备实际相机，逐个尝试绑定。
 */
@Composable
fun CameraFrameGrabber(
    modifier: Modifier = Modifier,
    onFrame: (Bitmap) -> Unit,
    onCameraBound: (Boolean, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val boundCallback = rememberUpdatedState(onCameraBound)

    DisposableEffect(lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var providerRef: ProcessCameraProvider? = null

        val bind = Runnable {
            val provider = try {
                future.get()
            } catch (e: Exception) {
                Log.e(TAG, "CameraX 初始化失败", e)
                boundCallback.value(false, "CameraX 初始化失败: ${e.message}")
                return@Runnable
            }
            providerRef = provider

            for (selector in buildSelectorCandidates(provider)) {
                // 先尝试希望的 640x480；部分 UVC 摄像头只支持更高分辨率，
                // 约束过严会导致 use case 无法解析，因此再退化为完全不限制分辨率
                for (useResolutionSelector in listOf(true, false)) {
                    try {
                        provider.unbindAll()
                        val analysis = ImageAnalysis.Builder()
                            .apply {
                                if (useResolutionSelector) {
                                    setResolutionSelector(
                                        ResolutionSelector.Builder()
                                            .setResolutionStrategy(
                                                ResolutionStrategy(
                                                    Size(640, 480),
                                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                                )
                                            )
                                            .build()
                                    )
                                }
                            }
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        analysis.setAnalyzer(executor) { proxy: ImageProxy ->
                            val bitmap = proxy.toBitmapRotated()
                            proxy.close()
                            if (bitmap != null) onFrame(bitmap)
                        }
                        provider.bindToLifecycle(lifecycleOwner, selector, analysis)
                        Log.i(
                            TAG,
                            "相机绑定成功: lensFacing=${selector.lensFacing ?: "ANY"}, 分辨率约束=$useResolutionSelector"
                        )
                        boundCallback.value(true, "")
                        return@Runnable
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "该相机/用例组合不可用，尝试下一个: ${e.message}")
                    } catch (e: Exception) {
                        Log.w(TAG, "绑定失败，尝试下一个组合", e)
                    }
                }
            }
            val cameraReport = try {
                provider.availableCameraInfos.joinToString { info ->
                    "{lensFacing=${info.lensFacing}, impl=${info.implementationType}}"
                }
            } catch (e: Exception) {
                "读取失败: ${e.message}"
            }
            Log.e(TAG, "所有相机选择器与用例组合均绑定失败；设备相机: $cameraReport")
            boundCallback.value(false, "未找到可用相机：设备相机 $cameraReport")
        }
        future.addListener(bind, ContextCompat.getMainExecutor(context))

        onDispose {
            providerRef?.unbindAll()
            executor.shutdown()
        }
    }

    // 不额外绑定 Preview：帧由 FaceOverlayCanvas 绘制，这里仅占位保持 modifier 生效
    Box(modifier)
}

/**
 * 生成候选相机选择器：优先使用设备实际相机的精确 selector（不依赖 lensFacing 元数据），
 * 再补上「任意相机」与默认前/后置，覆盖开发板 CameraValidator 校验失败的场景。
 */
private fun buildSelectorCandidates(provider: ProcessCameraProvider): List<CameraSelector> {
    val infos = try {
        provider.availableCameraInfos
    } catch (e: Exception) {
        Log.w(TAG, "读取相机列表失败", e)
        emptyList()
    }
    val ordered = infos.sortedBy { info ->
        when (info.lensFacing) {
            CameraSelector.LENS_FACING_EXTERNAL -> 0
            CameraSelector.LENS_FACING_BACK -> 1
            CameraSelector.LENS_FACING_FRONT -> 2
            else -> 3
        }
    }
    return buildList {
        ordered.forEach { add(it.cameraSelector) }
        // 不过滤任何相机，让 CameraX 自行选择第一个可用项
        add(CameraSelector.Builder().addCameraFilter { cameraInfos -> cameraInfos }.build())
        add(CameraSelector.DEFAULT_BACK_CAMERA)
        add(CameraSelector.DEFAULT_FRONT_CAMERA)
    }
}

/**
 * 摄像头物理安装方向补偿：画面需逆时针旋转 90°。
 * Android Matrix 的正角度为顺时针，因此逆时针 90° 记作 -90f。
 * 更换安装方向时改成：0f(不转) / 90f(顺时针90°) / -90f(逆时针90°) / 180f。
 */
private const val MOUNT_ROTATION_DEGREES = -90f

/**
 * 将 ImageProxy 转为 Bitmap，并叠加「传感器方向 + 设备安装方向」旋转。
 * 检测与 UI 绘制都基于这张旋转后的 Bitmap，人脸框坐标可保持一致。
 */
private fun ImageProxy.toBitmapRotated(): Bitmap? {
    return try {
        val bmp = yuv420ToBitmap() ?: return null
        val rotation = imageInfo.rotationDegrees.toFloat() + MOUNT_ROTATION_DEGREES
        val normalized = ((rotation % 360f) + 360f) % 360f
        if (normalized == 0f) bmp else rotateBitmap(bmp, normalized)
    } catch (e: Exception) {
        Log.e(TAG, "帧转换失败", e)
        null
    }
}

/**
 * CameraX 1.3.x 未提供 ImageProxy.toBitmap()（该扩展自 1.4.0 才有），
 * 这里把 YUV_420_888 的三个 plane 重排为 NV21，再经 YuvImage 压缩成 JPEG 解码为 Bitmap。
 */
private fun ImageProxy.yuv420ToBitmap(): Bitmap? {
    if (format != ImageFormat.YUV_420_888 || planes.size < 3) return null
    val w = width
    val h = height
    val yPlane = planes[0]
    val uPlane = planes[1]
    val vPlane = planes[2]
    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer

    val nv21 = ByteArray(w * h + w * h / 2)
    var pos = 0
    for (row in 0 until h) {
        val rowStart = row * yPlane.rowStride
        for (col in 0 until w) {
            nv21[pos++] = yBuf.get(rowStart + col * yPlane.pixelStride)
        }
    }
    val chromaH = h / 2
    val chromaW = w / 2
    pos = w * h
    for (row in 0 until chromaH) {
        val vRow = row * vPlane.rowStride
        val uRow = row * uPlane.rowStride
        for (col in 0 until chromaW) {
            // NV21 的色度顺序是 VU
            nv21[pos++] = vBuf.get(vRow + col * vPlane.pixelStride)
            nv21[pos++] = uBuf.get(uRow + col * uPlane.pixelStride)
        }
    }

    val yuvImage = YuvImage(nv21, ImageFormat.NV21, w, h, null)
    val jpeg = ByteArrayOutputStream()
    if (!yuvImage.compressToJpeg(Rect(0, 0, w, h), 90, jpeg)) return null
    val bytes = jpeg.toByteArray()
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

private fun rotateBitmap(src: Bitmap, degrees: Float): Bitmap {
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
}

private const val TAG = "CameraFrameGrabber"
