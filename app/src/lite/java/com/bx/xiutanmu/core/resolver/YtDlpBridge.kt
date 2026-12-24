package com.bx.xiutanmu.core.resolver

import android.content.Context

/** Lite 版占位：不引入 youtubedl-android，保持包体极简 */
object YtDlpBridge {
    fun fetchPlaylistMetadata(
        context: Context,
        url: String,
        start: Int = 1,
        end: Int = 25,
    ): Result<List<AuthorWorkItem>> = Result.failure(UnsupportedOperationException("Lite 版未内置 yt-dlp"))
}
