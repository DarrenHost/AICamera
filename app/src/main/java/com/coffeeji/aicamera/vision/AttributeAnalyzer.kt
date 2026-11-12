package com.coffeeji.aicamera.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.coffeeji.aicamera.state.FaceAttribute
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.support.tensorbuffer.TensorBuffer

/**
 * 基于多个轻量 TFLite 模型的人脸属性分析器：性别、年龄、表情、口罩。
 *
 * 默认规格对应已验证的开源模型（见 app/src/main/assets/README.md）：
 *  - gender.tflite / age.tflite / emotion_ferplus.tflite 来自 EdgeFaceAnalyzer，
 *    输入均为 224x224、RGB、float 原始像素值(0..255，不归一化、不均值减除)。
 *  - gender 输出为单个 sigmoid(>0.5=女)；age 6 类、expression 8 类 softmax。
 *  - mask_detector.tflite 为口罩二分类(输入 224x224，归一化[0,1])，输出 1(sigmoid)或 2(softmax) 均可。
 *
 * 若替换成其他模型，只需修改下方 ModelSpec 的 inputW/H、channels、bgr、mean、scale、raw、labels 即可。
 */
class AttributeAnalyzer(private val context: Context) {

    private data class ModelSpec(
        val assetName: String,
        val inputW: Int,
        val inputH: Int,
        val channels: Int,      // 1=灰度, 3=彩色
        val bgr: Boolean,       // 是否交换 R/B
        val mean: FloatArray?,  // 逐通道均值减除(长度3) 或 null
        val scale: Float,       // 缩放系数（非 raw 模式下 = 1/255 等）
        val raw: Boolean,       // true: 直接使用 0..255 像素值；false: 除以255*scale
        val labels: List<String>,
        val map: ModelSpec.(FloatArray) -> Pair<String, Float>
    )

    private val genderSpec = ModelSpec(
        assetName = "gender.tflite",
        inputW = 224, inputH = 224, channels = 3, bgr = false,
        mean = null, scale = 1.0f, raw = true, labels = emptyList(),
        map = { out ->
            val p = out[0]
            if (p >= 0.5f) "Female" to p else "Male" to (1f - p)
        }
    )

    private val ageSpec = ModelSpec(
        assetName = "age.tflite",
        inputW = 224, inputH = 224, channels = 3, bgr = false,
        mean = null, scale = 1.0f, raw = true,
        labels = listOf("Infant/Toddler", "Child", "Teenager", "Young Adult", "Adult", "Elderly"),
        map = { out -> val i = out.argmax(); labels[i] to out[i] }
    )

    private val emotionSpec = ModelSpec(
        assetName = "emotion_ferplus.tflite",
        inputW = 224, inputH = 224, channels = 3, bgr = false,
        mean = null, scale = 1.0f, raw = true,
        labels = listOf("Angry", "Contempt", "Disgust", "Fear", "Happy", "Neutral", "Sad", "Surprise"),
        map = { out -> val i = out.argmax(); labels[i] to out[i] }
    )

    private val maskSpec = ModelSpec(
        assetName = "mask_detector.tflite",
        inputW = 224, inputH = 224, channels = 3, bgr = false,
        mean = null, scale = 1.0f / 255.0f, raw = false,
        labels = listOf("WithMask", "WithoutMask"),
        map = { out ->
            if (out.size == 1) {
                val p = out[0]
                if (p >= 0.5f) "WithMask" to p else "WithoutMask" to (1f - p)
            } else {
                val i = out.argmax()
                labels[i] to out[i]
            }
        }
    )

    private val specs = listOf(genderSpec, ageSpec, emotionSpec, maskSpec)
    private val interpreters = HashMap<String, InterpreterBundle>()
    var backend: String = "CPU"
        private set

    /** 已成功加载的模型数量，用于启动进度统计 */
    val loadedModelCount: Int get() = interpreters.size
    val totalModelCount: Int get() = specs.size

    /**
     * 逐个加载模型（须在后台线程调用），每加载完一个回调一次进度。
     * 单个模型失败不会中断其它模型，仅降级为 N/A。
     */
    fun initialize(onProgress: (loaded: Int, total: Int, assetName: String) -> Unit) {
        var combined = "CPU"
        var loaded = 0
        for (spec in specs) {
            try {
                val bundle = ModelLoader.loadInterpreter(context, spec.assetName)
                interpreters[spec.assetName] = bundle
                loaded++
                if (bundle.backend != "CPU") combined = bundle.backend
            } catch (e: Throwable) {
                // 模型加载期间的 LinkageError 等 Error 也要拦下，缺失模型只应降级为 N/A
                Log.w(TAG, "模型 ${spec.assetName} 不可用: ${e.javaClass.simpleName}: ${e.message}")
            }
            onProgress(loaded, specs.size, spec.assetName)
        }
        backend = combined
    }

    fun analyze(faceBitmap: Bitmap): FaceAttribute {
        // map 是带 receiver 的函数类型，需按 (receiver, arg) 形式调用
        val gender = runSpec(genderSpec, faceBitmap)?.let { genderSpec.map(genderSpec, it) }
        val age = runSpec(ageSpec, faceBitmap)?.let { ageSpec.map(ageSpec, it) }
        val emotion = runSpec(emotionSpec, faceBitmap)?.let { emotionSpec.map(emotionSpec, it) }
        val mask = runSpec(maskSpec, faceBitmap)?.let { maskSpec.map(maskSpec, it) }
        val confValues = listOfNotNull(gender?.second, age?.second, emotion?.second, mask?.second)
        val confidence = if (confValues.isEmpty()) 0f else confValues.average().toFloat()
        return FaceAttribute(
            ageRange = age?.first ?: "N/A",
            gender = gender?.first ?: "N/A",
            emotion = emotion?.first ?: "N/A",
            mask = mask?.first ?: "N/A",
            confidence = confidence
        )
    }

    private fun runSpec(spec: ModelSpec, faceBitmap: Bitmap): FloatArray? {
        val bundle = interpreters[spec.assetName] ?: return null
        val input = preprocess(faceBitmap, spec)
        val interpreter: Interpreter = bundle.interpreter
        val outShape = interpreter.getOutputTensor(0).shape()
        val output = TensorBuffer.createFixedSize(outShape, DataType.FLOAT32)
        interpreter.run(input.buffer, output.buffer)
        return output.floatArray
    }

    private fun preprocess(bitmap: Bitmap, spec: ModelSpec): TensorBuffer {
        val resized = Bitmap.createScaledBitmap(bitmap, spec.inputW, spec.inputH, true)
        val capacity = 1 * spec.inputH * spec.inputW * spec.channels
        val arr = FloatArray(capacity)
        var i = 0
        for (y in 0 until spec.inputH) {
            for (x in 0 until spec.inputW) {
                val px = resized.getPixel(x, y)
                if (spec.channels == 1) {
                    val lum = 0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
                    arr[i++] = if (spec.raw) lum else lum / 255f * spec.scale
                } else {
                    val r = Color.red(px).toFloat()
                    val g = Color.green(px).toFloat()
                    val b = Color.blue(px).toFloat()
                    if (spec.bgr) {
                        arr[i++] = if (spec.raw) b else (if (spec.mean != null) (b - spec.mean[2]) * spec.scale else b / 255f * spec.scale)
                        arr[i++] = if (spec.raw) g else (if (spec.mean != null) (g - spec.mean[1]) * spec.scale else g / 255f * spec.scale)
                        arr[i++] = if (spec.raw) r else (if (spec.mean != null) (r - spec.mean[0]) * spec.scale else r / 255f * spec.scale)
                    } else {
                        arr[i++] = if (spec.raw) r else (if (spec.mean != null) (r - spec.mean[0]) * spec.scale else r / 255f * spec.scale)
                        arr[i++] = if (spec.raw) g else (if (spec.mean != null) (g - spec.mean[1]) * spec.scale else g / 255f * spec.scale)
                        arr[i++] = if (spec.raw) b else (if (spec.mean != null) (b - spec.mean[2]) * spec.scale else b / 255f * spec.scale)
                    }
                }
            }
        }
        val buf = TensorBuffer.createFixedSize(intArrayOf(1, spec.inputH, spec.inputW, spec.channels), DataType.FLOAT32)
        buf.loadArray(arr)
        return buf
    }

    fun release() {
        interpreters.values.forEach { it.interpreter.close() }
        interpreters.clear()
    }
}

private fun FloatArray.argmax(): Int {
    var max = -Float.MAX_VALUE
    var idx = 0
    for (i in indices) {
        if (this[i] > max) {
            max = this[i]
            idx = i
        }
    }
    return idx
}

private const val TAG = "AttributeAnalyzer"
