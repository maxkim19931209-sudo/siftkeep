package com.bx.xiutanmu.core.audio

/**
 * 音频格式表：供嗅探分类、文件命名与 MediaStore 归档共用。
 * M1 仅做识别；音频提取/转码等能力不在本阶段范围内。
 */
object AudioFormats {

    private val EXT_TO_MIME = mapOf(
        "mp3" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "aac" to "audio/aac",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "opus" to "audio/opus",
        "flac" to "audio/flac",
        "wav" to "audio/wav",
        "weba" to "audio/webm",
        "amr" to "audio/amr",
    )

    /** 扩展名 → MIME；非音频返回 null */
    fun mimeForExtension(ext: String): String? = EXT_TO_MIME[ext.lowercase()]

    /** MIME → 首选扩展名 */
    fun extensionForMime(mime: String): String? =
        EXT_TO_MIME.entries.firstOrNull { it.value == mime.lowercase() }?.key

    fun isAudioMime(mime: String?): Boolean = mime?.lowercase()?.startsWith("audio/") == true
}
