package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.launch

/** 软件级合规声明与责任边界（复用于使用指南、关于澄镜与首次启动须知） */
object ComplianceNotices {
    const val SHORT_SUMMARY =
        "1. 中立工具定位：澄镜 · Siftkeep 是独立实现的开源本地工具（GPL-3.0），不提供、不托管、不聚合任何音视频内容，不含访问控制规避模块。\n" +
            "2. 用户自担责任：用户应自行核实所访问、保存、转写、推送或分享内容的合法性与授权范围，遵守法律法规及目标站点条款，相关责任由用户独立承担。\n" +
            "3. 严禁违规用途：严禁用于突破 DRM/加密/付费墙、自动化高频请求或未经授权传播受保护内容。\n" +
            "4. 本地无监控与网络安全：零统计、零广告、零云端服务器，不信任用户 CA 证书，所有数据与 Keystore 加密凭证仅存本机；依据 GPL-3.0 按原样提供。\n" +
            "5. AI 处理边界：AI 仅在用户主动发起时处理内置浏览器当前公开网页或用户主动导入本地「库」内的内容，不扫描、不读取手机其他目录与其他应用数据。\n" +
            "6. 第三方 AI 与插件源：BYOK 主动发起的文本/音频/抽帧直传所选服务商，受其隐私政策约束；插件模型源自第三方开源仓库/镜像，SHA-256 仅作完整性校验。\n" +
            "7. 加密保险箱与 AI 结果提示：保险箱与检索、AI 记忆、足迹、归档物理隔离，开发者无后门，遗忘凭证无法找回；AI 生成内容仅供参考，请结合原文件复核。\n" +
            "8. 远程归档责任：WebDAV / NAS 归档仅在用户配置后直连目标地址，因目标设备或网络配置导致的数据风险由用户自行承担。"

    val FULL_CLAUSES: List<Pair<String, String>> = listOf(
        "1. 中立工具定位" to "澄镜 · Siftkeep 是一款独立实现的开源本地工具（GPL-3.0），定位为隐私浏览器与个人本地媒体整理软件。开发者不提供、不托管、不聚合、不搜索、不分发任何音视频内容，亦不内置任何第三方平台的解析脚本、共享账号或访问控制规避模块。",
        "2. 用户行为与全部责任" to "用户应对使用本软件访问、保存、转写、推送或分享的一切内容自行核实合法性与授权范围，并自行遵守所在地法律法规及目标网站的服务条款。因用户使用本软件从事侵权、盗版、未经授权的传播、商业滥用、恶意高频请求、违反平台规则或其他违法违规行为所产生的一切法律责任与损失，均由用户本人独立承担，与开发者无关。",
        "3. 严禁用途" to "本软件严禁用于突破 DRM 数字版权保护、加密传输、付费墙或会员鉴权；对任何网站实施自动化高频请求、压测或干扰服务；未经权利人许可公开传播、二次销售受保护内容；以及其他任何违法用途。所有功能均需用户主动操作触发。",
        "4. 本地化与无监控" to "零统计 SDK、零广告 SDK、零开发者云端服务器；所有本地库索引、标签、文稿缓存、NAS 凭证与 AI API Key 均仅保存在用户设备本地（敏感凭证经系统 Keystore 加密），开发者不具备远程审查或干预用户设备的能力。",
        "5. AI 处理边界与按原样提供（AS IS）" to "AI 仅在用户主动发起时处理内置浏览器当前公开网页或用户主动导入本地「库」内的内容，绝不扫描手机其他目录与其他应用数据。依据 GPL-3.0 协议本软件按“原样”提供，不附带明示或默示担保。",
        "6. 第三方 AI 与插件源" to "BYOK 模式下主动发起的文本、音频或视频抽帧将直传用户所选的第三方服务商，受其服务条款与隐私政策约束；离线插件模型源自第三方开源仓库或镜像站点，SHA-256 仅用于文件下载完整性校验。",
        "7. 加密保险箱与 AI 结果提示" to "本地加密保险箱与全文检索、AI 记忆、澄镜足迹、远程归档完全物理隔离，开发者无任何后门，遗忘密码或清除应用数据后密文无法找回；AI 生成的摘要、转写与画面分析仅供参考，请务必结合原文件复核。",
        "8. 远程归档责任" to "WebDAV / NAS 远程归档仅在用户自行配置端点与凭据后直连目标地址，因目标设备权限、证书、磁盘故障或网络环境配置导致的数据丢失或泄露风险由用户自行承担。",
    )
}

/**
 * 「使用指南」全屏二级页（4 大可折叠章节 + 一键填入免费预设 + 6 条 FAQ + 合规与责任边界）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserGuideOverlay(
    container: AppContainer,
    onClose: () -> Unit,
    onGoBrowse: () -> Unit,
    onGoLibrary: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    BackHandler { onClose() }

    var ch1 by remember { mutableStateOf(true) }
    var ch2 by remember { mutableStateOf(false) }
    var ch3 by remember { mutableStateOf(true) }
    var ch4 by remember { mutableStateOf(false) }
    var ch5 by remember { mutableStateOf(false) }
    var ch6 by remember { mutableStateOf(false) }
    var chFaq by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        MistBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, "返回", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("使用指南", color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("澄镜 · Siftkeep v1.0.0", color = p.inkSecondary, fontSize = 11.5.sp)
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. 快速上手（三步用起来）
                item {
                    GuideSectionCard("1. 快速上手（三步用起来）", ch1, { ch1 = !ch1 }) {
                        GuideBullet("浏览与保存：在「浏览」页打开公开网页，切换移动/桌面视图，点击右上角保存图标将常规公开媒体存入「库」；点「地址」可快速粘贴、清空、存书签、页内查找。")
                        GuideBullet("导入本地素材：在「库」页点顶栏「+」，支持导入本地视频、音频、图片或 PDF，也可随时新建短笔记。")
                        GuideBullet("搜索引擎切换：在「设置 → 1. 外观与浏览」自由切换默认搜索引擎（Bing / DuckDuckGo / 百度 / Google）。")
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("去浏览页", filled = true) { onClose(); onGoBrowse() }
                            PillButton("前往媒体库") { onClose(); onGoLibrary() }
                        }
                    }
                }

                // 2. 媒体库、播单与呼吸光带播放器
                item {
                    GuideSectionCard("2. 媒体库、播单与呼吸光带播放器", ch2, { ch2 = !ch2 }) {
                        GuideBullet("整理与多选：支持按类型筛选（视频 / 音频 / 图片 / 文档 / 笔记 / 收藏）、排序、标签管理、批量加标签与批量加播单。")
                        GuideBullet("播单连播：在「播单」中点「▶ 播放全部」进入暗房全屏播放器，支持上下滑动切换连播，始终按视频原比例显示不变形。")
                        GuideBullet("底部光带圆标：有在播或续播记录时，底栏右侧并排出现律动光带圆标；点一下弹出轻量控制卡，可快速续播、切下一条或关闭。")
                        GuideBullet("安全承诺：移出「库」仅删除应用内索引记录，绝不删除手机相册或磁盘原文件。")
                        Spacer(Modifier.height(6.dp))
                        PillButton("前往媒体库", filled = true) { onClose(); onGoLibrary() }
                    }
                }

                // 3. AI 指令、拟真语音与本地记忆
                item {
                    GuideSectionCard("3. AI 指令、拟真语音与本地记忆", ch3, { ch3 = !ch3 }) {
                        GuideBullet("AI 处理边界：可协助在内置浏览器打开公开网页或搜索页、识别当前页常规公开媒体、查看任务队列，以及分析你主动存入「库」内的文件；绝不扫描手机其他目录与其他应用数据，不碰 DRM/付费墙内容。")
                        GuideBullet("常用模板：在「AI 指令」顶栏点「模板」，一键复用整理成行动清单、核心观点与金句、结构化笔记、对比库内素材等常用指令。")
                        GuideBullet("情感语音（TTS）：默认关闭朗读；在「设置 → 6. AI 服务配置」可选系统本地语音，或自填 OpenAI 兼容接口 / Fish Audio 原生接口（Base URL 填 https://api.fish.audio，Model 可填 s3-pro-free，Voice 填音色 reference_id），失败时自动回落本地语音并显示脱敏错误码。")
                        GuideBullet("本地 AI 记忆（模型是租的，记忆是你的）：在「AI 记忆」中添加偏好、规则与纠错，切换不同模型自动生效；支持复制 Markdown/JSON 及备份到 WebDAV NAS（严格排除 API Key、密码与保险箱数据）。")
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("去配置 AI 服务", filled = true) { onClose(); onOpenSettings() }
                            PillButton("一键填入智谱预设") {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setAiBaseUrl("https://open.bigmodel.cn/api/paas/v4")
                                    container.settings.setAiModel("glm-4.5-flash")
                                }
                                context.toast("已填入智谱 LLM 预设，请粘贴 API Key 后保存")
                                onClose()
                                onOpenSettings()
                            }
                            PillButton("一键填入 ASR 预设") {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setAsrBaseUrl("https://api.siliconflow.cn/v1")
                                    container.settings.setAsrModel("FunAudioLLM/SenseVoiceSmall")
                                }
                                context.toast("已填入硅基流动 ASR 预设，请粘贴 ASR Key 后保存")
                                onClose()
                                onOpenSettings()
                            }
                        }
                    }
                }

                // 4. 本地加密保险箱（隐私硬隔离）
                item {
                    GuideSectionCard("4. 本地加密保险箱（隐私硬隔离）", ch4, { ch4 = !ch4 }) {
                        GuideBullet("硬件级加密：使用 Android Keystore + 流式分块 AES-256-GCM 本机加密存储，支持指纹/面容与加盐 6 位 PIN 解锁，退后台自动上锁，全程开启防截屏/防录屏（FLAG_SECURE）。")
                        GuideBullet("物理硬隔离：保险箱内任何文件与笔记绝不进入系统相册、AI 工具检索、AI 记忆、全文索引、播单或续播圆标；移入、移出与永久粉碎删除均须二次确认。")
                    }
                }

                // 5. WebDAV / NAS 归档与空间体检
                item {
                    GuideSectionCard("5. WebDAV / NAS 归档与空间体检", ch5, { ch5 = !ch5 }) {
                        GuideBullet("NAS 归档：在「设置 → 5. NAS 与远程推送」配置 WebDAV（支持私有网段 HTTP 或公网 HTTPS），可将普通库文件单条推送，或在插件中心按规则增量归档至 NAS（物理隔离自动跳过保险箱）。")
                        GuideBullet("两级空间体检：在「我的 → 两级空间体检」可安全清理临时缓存、失败残余碎片与孤立缩略图，并审阅大文件与疑似重复项（默认绝不自动删除原件）。")
                        Spacer(Modifier.height(6.dp))
                        PillButton("去配置 WebDAV / NAS", filled = true) { onClose(); onOpenSettings() }
                    }
                }

                // 6. 插件中心与开源说明
                item {
                    GuideSectionCard("6. 插件中心与开源说明", ch6, { ch6 = !ch6 }) {
                        GuideBullet("三大分类：插件中心分为「双手工具」（5 项内置零 Token 确定性工具开关）、「端侧离线 AI」（按本机内存分档推荐，未接通推理引擎的条目明确标注「即将支持」）、「云端生态」（BYOK 热插拔接口）。")
                        GuideBullet("开源承诺：澄镜 · Siftkeep 采用 GPL-3.0 开源免费，零统计、零广告、无开发者中心服务器，所有 API Key 与凭据仅经系统 Keystore 加密存本机。")
                    }
                }

                // 7. 常见问题与排错速查
                item {
                    GuideSectionCard("7. 常见问题与排错速查", chFaq, { chFaq = !chFaq }) {
                        FaqItem("预览画面黑屏但进度条在走？", "部分站点需携带网页请求头或编码不支持在线直放，请先保存至本地「库」后播放。")
                        FaqItem("点「摘要」提示未检测到外挂字幕？", "部分短视频为画面硬字幕，不含外挂字幕轨；按第 3 章配置 ASR 语音转写接口后即可自动听写提炼。")
                        FaqItem("Fish Audio 或 API 调用报 401 / 超时？", "核对 Base URL 末尾无多余空格，确认 Key 复制完整（程序会自动去除误粘的 Bearer 前缀）且账号有可用额度。")
                        FaqItem("切换浅色/深色桌面图标后没立刻变化？", "Android 系统桌面图标缓存刷新需要数秒，属正常现象。")
                        FaqItem("看视频画面提示不支持视觉？", "当前模型为纯文本模型（如 deepseek-chat），请在设置中开启并填入支持视觉的 VLM 模型（如 glm-4v-flash）。")
                    }
                }

                // 章节 7：软件级合规声明与责任边界（固定展开展示）
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("合规声明与责任边界", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        ComplianceNotices.FULL_CLAUSES.forEachIndexed { idx, (title, body) ->
                            if (idx > 0) HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(title, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(body, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideSectionCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val p = Xiu.palette
    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (expanded) "收起" else "展开", color = p.inkSecondary, fontSize = 12.sp)
        }
        if (expanded) {
            HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
            content()
        }
    }
}

@Composable
private fun GuideBullet(text: String) {
    val p = Xiu.palette
    Text("· $text", color = p.ink, fontSize = 12.5.sp, lineHeight = 19.sp)
}

@Composable
private fun FaqItem(q: String, a: String) {
    val p = Xiu.palette
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Q：$q", color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
        Text("A：$a", color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}
