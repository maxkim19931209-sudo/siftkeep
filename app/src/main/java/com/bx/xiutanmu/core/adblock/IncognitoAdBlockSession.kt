package com.bx.xiutanmu.core.adblock

/**
 * 纯 Kotlin 无痕会话盾牌隔离状态机（供 [AdBlocker] 行为校验与单元测试使用）：
 * - 进入无痕会话后：盾牌默认强制启用，不继承普通模式白名单，规则正常命中；
 * - 无痕会话内的单站放行仅存于内存，不写磁盘，不污染普通模式白名单；
 * - 退出无痕会话后：自动清空内存级单站放行与本页计数，恢复普通模式配置。
 */
class IncognitoAdBlockSession(
    private val matcher: DomainSuffixMatcher,
    private var normalEnabled: Boolean = true,
    private val normalAllowedHosts: MutableSet<String> = mutableSetOf(),
) {
    var incognitoActive: Boolean = false
        private set

    private val incognitoAllowedHosts: MutableSet<String> = mutableSetOf()
    var diskWrites: Int = 0
        private set
    var blockedCount: Int = 0
        private set

    fun setIncognito(active: Boolean) {
        if (incognitoActive == active) return
        incognitoActive = active
        incognitoAllowedHosts.clear()
        if (!active) blockedCount = 0
    }

    fun isShieldEnabled(): Boolean = if (incognitoActive) true else normalEnabled

    fun shouldBlock(requestHost: String, pageHost: String?): Boolean {
        if (!isShieldEnabled()) return false
        val normPage = pageHost?.trim()?.lowercase()?.removePrefix("www.")
        val allowed = if (incognitoActive) incognitoAllowedHosts else normalAllowedHosts
        if (normPage != null && normPage in allowed) return false
        val hit = matcher.matches(requestHost)
        if (hit) blockedCount++
        return hit
    }

    fun toggleHostAllowed(pageHost: String): Boolean {
        val norm = pageHost.trim().lowercase().removePrefix("www.")
        if (incognitoActive) {
            return if (norm in incognitoAllowedHosts) {
                incognitoAllowedHosts.remove(norm)
                false
            } else {
                incognitoAllowedHosts.add(norm)
                true
            }
        }
        diskWrites++
        return if (norm in normalAllowedHosts) {
            normalAllowedHosts.remove(norm)
            false
        } else {
            normalAllowedHosts.add(norm)
            true
        }
    }

    fun currentNormalAllowedHosts(): Set<String> = normalAllowedHosts.toSet()
}
