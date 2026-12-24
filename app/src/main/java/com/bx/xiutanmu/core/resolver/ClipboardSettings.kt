package com.bx.xiutanmu.core.resolver

import android.content.ClipboardManager
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.clipboardStore by preferencesDataStore(name = "clipboard")

/**
 * 剪贴板识别设置。
 *
 * 默认关闭「自动预览」：关闭时只读取剪贴板的描述信息（是否有文本、时间戳），
 * 不读取内容，因此不会触发系统「已读取剪贴板」提示；用户点「前往」时才真正读取。
 * 读取结果只在本地使用，不上传。
 */
class ClipboardSettings(private val context: Context) {

    val autoPreview: Flow<Boolean> = context.clipboardStore.data.map { it[KEY_AUTO_PREVIEW] ?: false }

    suspend fun setAutoPreview(value: Boolean) {
        context.clipboardStore.edit { it[KEY_AUTO_PREVIEW] = value }
    }

    /** 不读取内容，仅判断剪贴板是否有文本；返回剪贴板时间戳，无文本返回 null */
    fun peekTextStamp(): Long? = runCatching {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
        val desc = cm.primaryClipDescription ?: return null
        if (desc.hasMimeType("text/*")) desc.timestamp else null
    }.getOrNull()

    private companion object {
        val KEY_AUTO_PREVIEW = booleanPreferencesKey("auto_preview")
    }
}
