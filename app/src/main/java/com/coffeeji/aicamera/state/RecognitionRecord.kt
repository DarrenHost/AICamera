package com.coffeeji.aicamera.state

/**
 * 一条识别结果快照，用于左上角滚动日志。
 * [zh] / [en] 为同一结果的中文、英文描述。
 */
data class RecognitionRecord(
    val id: Long,
    val time: String,
    val faceCount: Int,
    val zh: String,
    val en: String,
    val confidence: Float
)

/** 属性英文标签（模型原始输出）与中文对照 */
object AttributeI18n {

    private val UNKNOWN_ZH = "未知"

    fun genderZh(value: String): String = when (value) {
        "Male" -> "男"
        "Female" -> "女"
        else -> UNKNOWN_ZH
    }

    fun ageZh(value: String): String = when (value) {
        "Infant/Toddler" -> "婴幼儿"
        "Child" -> "儿童"
        "Teenager" -> "青少年"
        "Young Adult" -> "青年"
        "Adult" -> "成年"
        "Elderly" -> "老年"
        else -> UNKNOWN_ZH
    }

    fun emotionZh(value: String): String = when (value) {
        "Angry" -> "愤怒"
        "Contempt" -> "轻蔑"
        "Disgust" -> "厌恶"
        "Fear" -> "恐惧"
        "Happy" -> "开心"
        "Neutral" -> "平静"
        "Sad" -> "悲伤"
        "Surprise" -> "惊讶"
        else -> UNKNOWN_ZH
    }

    fun maskZh(value: String): String = when (value) {
        "WithMask" -> "已戴口罩"
        "WithoutMask" -> "未戴口罩"
        else -> UNKNOWN_ZH
    }

    /** 中文一行：男 · 青年 · 开心 · 未戴口罩 */
    fun describeZh(attr: FaceAttribute): String = listOf(
        genderZh(attr.gender),
        ageZh(attr.ageRange),
        emotionZh(attr.emotion),
        maskZh(attr.mask)
    ).joinToString(" · ")

    /** 英文一行：模型原始标签，便于与中文对照 */
    fun describeEn(attr: FaceAttribute): String = listOf(
        attr.gender,
        attr.ageRange,
        attr.emotion,
        attr.mask
    ).joinToString(" · ")

    /** 是否具备有效识别内容（全为 N/A 时不入日志） */
    fun hasResult(attr: FaceAttribute): Boolean =
        attr.gender != "N/A" || attr.ageRange != "N/A" ||
            attr.emotion != "N/A" || attr.mask != "N/A"
}
