package com.bx.xiutanmu.ui.common

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * 澄镜 · Siftkeep 统一克制触感语言（原生 View.performHapticFeedback，遵循全局开关与系统震动偏好）。
 */
object SiftkeepHaptics {

    @Volatile
    var enabled: Boolean = true

    /** 极轻 tick：切换主题 / 开关 / 筛选胶囊 / 进度条跨整分钟刻度 */
    fun tick(view: View) {
        if (!enabled) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            HapticFeedbackConstants.TEXT_HANDLE_MOVE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(code)
    }

    /** 轻脆确认：加入下载队列 / 分享收进库 */
    fun confirm(view: View) {
        if (!enabled) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.KEYBOARD_TAP
        }
        view.performHapticFeedback(code)
    }

    /** 轻微成功反馈：下载完成入库 */
    fun success(view: View) {
        if (!enabled) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(code)
    }

    /** 拒绝反馈：生物锁验证失败 */
    fun reject(view: View) {
        if (!enabled) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
    }
}
