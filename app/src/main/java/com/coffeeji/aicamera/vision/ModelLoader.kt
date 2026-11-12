package com.coffeeji.aicamera.vision

import android.content.Context
import android.util.Log
import org.tensorflow.lite.Delegate
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate
import org.tensorflow.lite.support.common.FileUtil
import java.io.IOException
import java.nio.MappedByteBuffer

/**
 * 从 assets 加载 TFLite 模型，按 GPU -> NNAPI -> CPU 顺序选择推理后端。
 * 任一后端不可用都会安全回退到下一个，单个模型失败不会导致应用崩溃。
 */
object ModelLoader {

    fun loadInterpreter(context: Context, assetName: String): InterpreterBundle {
        val model = FileUtil.loadMappedFile(context, assetName)
        val backends: List<Pair<String, (() -> Delegate)?>> = listOf(
            "GPU" to { GpuDelegate() },
            "NNAPI" to { NnApiDelegate() },
            "CPU" to null
        )
        for ((name, factory) in backends) {
            val interpreter = tryCreate(model, name, factory)
            if (interpreter != null) return InterpreterBundle(interpreter, name)
        }
        // CPU 后端理论上必然成功；此处仅作兜底
        return InterpreterBundle(Interpreter(model), "CPU")
    }

    private fun tryCreate(
        model: MappedByteBuffer,
        name: String,
        delegateFactory: (() -> Delegate)?
    ): Interpreter? {
        var delegate: Delegate? = null
        return try {
            val options = Interpreter.Options()
            if (delegateFactory != null) {
                delegate = delegateFactory()
                options.addDelegate(delegate)
            }
            Interpreter(model, options)
        } catch (e: Throwable) {
            // NoClassDefFoundError / UnsatisfiedLinkError 属于 LinkageError(Error)，不是 Exception，
            // 必须捕获 Throwable 才能回退，否则会直接崩溃
            Log.w(TAG, "$name 后端不可用: ${e.javaClass.simpleName}: ${e.message}")
            try {
                delegate?.close()
            } catch (ignored: Throwable) {
                // 关闭 delegate 失败也不影响回退
            }
            null
        }
    }

    /** 判断 assets 中是否存在指定模型文件 */
    fun assetExists(context: Context, assetName: String): Boolean {
        return try {
            context.assets.open(assetName).use { true }
        } catch (e: IOException) {
            false
        }
    }
}

data class InterpreterBundle(val interpreter: Interpreter, val backend: String)

private const val TAG = "ModelLoader"
