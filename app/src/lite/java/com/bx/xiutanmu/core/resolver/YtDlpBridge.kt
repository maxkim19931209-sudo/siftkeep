package com.bx.xiutanmu.core.resolver

import android.content.Context
import java.io.File

data class YtDlpDirectMedia(
    val title: String,
    val directUrl: String,
    val mimeType: String,
    val isAudio: Boolean,
    val coverUrl: String?,
    val subtitleLangs: List<String> = emptyList(),
    val subtitleTrackUrl: String? = null,
)

data class YtDlpDownloadedFile(
    val file: File,
    val title: String,
    val mimeType: String,
    val isAudio: Boolean,
    val coverUrl: String?,
)

/** Lite 版占位：不引入 youtubedl-android */
object YtDlpBridge {
    fun isBareVideoIdTitle(title: String?, videoId: String? = null): Boolean {
        val t = title?.trim().orEmpty()
        if (t.isEmpty()) return true
        val bare = t.substringBeforeLast('.')
        if (!videoId.isNullOrBlank() && bare.equals(videoId.trim(), ignoreCase = true)) return true
        return bare.matches(Regex("""^(?i)(BV[0-9A-Za-z]{8,}|av\d+|video[_-]?\d+|siftkeep[_-]?\d*)$"""))
    }

    fun isSameRegistrableSite(urlA: String, urlB: String): Boolean = false

    fun previewSinglePublicVideo(
        context: Context,
        videoUrl: String,
        userAgent: String? = null,
        expectedSameSiteUrl: String? = null,
    ): Result<AuthorWorkItem> = Result.failure(UnsupportedOperationException("Lite 版未内置 yt-dlp"))

    fun previewLatestPublicVideo(
        context: Context,
        pageUrl: String,
        userAgent: String? = null,
        expectedSameSiteUrl: String? = null,
    ): Result<AuthorWorkItem> = Result.failure(UnsupportedOperationException("Lite 版未内置 yt-dlp"))

    fun fetchPlaylistMetadata(
        context: Context,
        url: String,
        start: Int = 1,
        end: Int = 25,
    ): Result<List<AuthorWorkItem>> = Result.failure(UnsupportedOperationException("Lite 版未内置 yt-dlp"))

    fun resolveDirectMedia(
        context: Context,
        url: String,
        audioOnly: Boolean = false,
    ): Result<YtDlpDirectMedia> = Result.failure(UnsupportedOperationException("Lite 版未内置 yt-dlp"))

    fun downloadMediaToFile(
        context: Context,
        url: String,
        workDir: File,
        audioOnly: Boolean = false,
        userAgent: String? = null,
    ): Result<YtDlpDownloadedFile> = Result.failure(UnsupportedOperationException("Lite 版未内置 yt-dlp"))

    fun transcodeToLightMp3(
        context: Context,
        inputFile: File,
        outputMp3: File,
        maxBytes: Long = 10L * 1024L * 1024L,
    ): Result<File> = Result.failure(UnsupportedOperationException("Lite 版未内置 ffmpeg"))

    fun computeSegmentRanges(
        totalDurationSec: Long,
        segmentSeconds: Int = 28,
        overlapSeconds: Int = 1,
    ): List<Pair<Int, Int>> = emptyList()

    fun segmentAudioToLightMp3(
        context: Context,
        inputFile: File,
        outDir: File,
        segmentSeconds: Int = 28,
        overlapSeconds: Int = 1,
        totalDurationSec: Long = 0L,
    ): Result<List<File>> = Result.failure(UnsupportedOperationException("Lite 版未内置 ffmpeg"))

    fun muxVideoAndAudio(
        context: Context,
        videoFile: File,
        audioFile: File,
        outputMp4: File,
    ): Result<File> = Result.failure(UnsupportedOperationException("Lite 版未内置 ffmpeg"))
}
