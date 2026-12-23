package com.bx.xiutanmu

import android.content.Context
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.core.bookmarks.BookmarkRepository
import com.bx.xiutanmu.core.browser.ImageSaver
import com.bx.xiutanmu.core.browser.WebHeaders
import com.bx.xiutanmu.core.database.AppDatabase
import com.bx.xiutanmu.core.download.DownloadRepository
import com.bx.xiutanmu.core.download.MediaStoreWriter
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 极简手写依赖容器（不引入 DI 框架以控制体积）。所有成员均为应用级单例、懒加载。
 */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    /** 应用级协程作用域：下载、存图等任务不随界面销毁而中断 */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val database: AppDatabase by lazy { AppDatabase.build(app) }
    val webHeaders: WebHeaders by lazy { WebHeaders(app) }
    val adBlocker: AdBlocker by lazy { AdBlocker(app, appScope) }
    val bookmarks: BookmarkRepository by lazy { BookmarkRepository(database.bookmarkDao()) }
    val mediaStore: MediaStoreWriter by lazy { MediaStoreWriter(app) }
    val sniffer: MediaSniffer by lazy { MediaSniffer(http, appScope, webHeaders::forUrl) }
    val downloads: DownloadRepository by lazy {
        DownloadRepository(app, database.downloadDao(), http, mediaStore, webHeaders, appScope)
    }
    val imageSaver: ImageSaver by lazy { ImageSaver(http, mediaStore, webHeaders) }

    /** 来自分享/外部打开的待处理链接，由界面消费后置空 */
    val pendingLink = MutableStateFlow<String?>(null)
}
