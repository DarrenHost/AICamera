package com.coffeeji.aicamera.avatar

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName

/**
 * 腾讯云数智人（云渲染）本地调试配置。
 *
 * 对应 assets/virtualman_config.json。appkey / accessToken 属于敏感信息，
 * 当前仅用于本机调试且不应提交到公开仓库；生产环境应由服务端下发后注入，
 * 不应随 APK 分发。
 */
data class VirtualmanConfig(
    @SerializedName("appkey") val appkey: String = "",
    @SerializedName("accessToken") val accessToken: String = "",
    @SerializedName("httpOrigin") val httpOrigin: String = "",
    @SerializedName("virtualmanProjectId") val virtualmanProjectId: String = "",
    @SerializedName("assetVirtualmanKey") val assetVirtualmanKey: String = "",
    @SerializedName("userId") val userId: String = "aicamera_client",
    @SerializedName("greeting") val greeting: String = ""
) {
    /** projectId 建流优先；两者都没有则无法建流 */
    val canBuildStream: Boolean
        get() = appkey.isNotBlank() && accessToken.isNotBlank() &&
            !isPlaceholder(appkey) && !isPlaceholder(accessToken) &&
            (virtualmanProjectId.isNotBlank() || assetVirtualmanKey.isNotBlank())

    private fun isPlaceholder(value: String) = value.startsWith("REPLACE_")

    companion object {
        private const val TAG = "VirtualmanConfig"
        private const val ASSET_NAME = "virtualman_config.json"

        fun load(context: Context): VirtualmanConfig {
            return try {
                val json = context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
                Gson().fromJson(json, VirtualmanConfig::class.java) ?: VirtualmanConfig()
            } catch (e: Exception) {
                Log.w(TAG, "读取 $ASSET_NAME 失败: ${e.message}")
                VirtualmanConfig()
            }
        }
    }
}
