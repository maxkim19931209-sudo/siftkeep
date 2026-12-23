package com.bx.xiutanmu

import android.app.Application

/** 应用入口：挂载依赖容器 */
class XiutanmuApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
