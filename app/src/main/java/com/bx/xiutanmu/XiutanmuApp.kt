package com.bx.xiutanmu

import android.app.Application
import com.bx.xiutanmu.core.diagnostics.CrashReporter

/** 应用入口：安装本地崩溃捕捉器并挂载依赖容器 */
class XiutanmuApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        container = AppContainer(this)
    }
}
