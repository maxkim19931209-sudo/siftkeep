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
        "1. 中立工具定位：澄镜 · Siftkeep 是独立实现的开源本地工具（GPL-3.0），不提供、不托管、不聚合任何音视频内容，不含访问控制绕过模块。\n" +
            "2. 用户自担责任：用户应自行核实所访问、保存、转写、推送或分享内容的合法性与授权范围，遵守法律法规及目标站点条款，相关责任由用户独立承担。\n" +
            "3. 严禁违规用途：严禁用于突破 DRM/加密/付费墙、自动化高频请求或未经授权传播受保护内容。\n" +
            "4. 本地无监控与网络安全：零统计、零广告、零云端服务器，不信任用户 CA 证书，所有数据与 Keystore 加密凭证仅存本机；依据 GPL-3.0 按原样提供。\n" +
            "5. AI 处理边界：AI 仅在用户主动发起时处理已存入本地「库」内的内容（文档、图片、视频、音频、PDF、笔记等），不主动访问、读取或处理库外网页及系统其他目录文件；默认不自动后台上传。"

    val FULL_CLAUSES: List<Pair<String, String>> = listOf(
        "中立工具定位" to "澄镜 · Siftkeep 是一款独立实现的开源本地工具（GPL-3.0），定位为隐私浏览器与个人本地媒体整理软件。开发者不提供、不托管、不聚合、不搜索、不分发任何音视频内容，亦不内置任何第三方平台的解析脚本、共享账号或访问控制绕过模块。",
        "用户行为与全部责任" to "用户应对使用本软件访问、保存、转写、推送或分享的一切内容自行核实合法性与授权范围，并自行遵守所在地法律法规及目标网站的服务条款。因用户使用本软件从事侵权、盗版、未经授权的传播、商业滥用、恶意高频请求、违反平台规则或其他违法违规行为所产生的一切法律责任与损失，均由用户本人独立承担，与开发者无关。",
        "严禁用途" to "本软件严禁用于绕过 DRM 数字版权保护、加密传输、付费墙或会员鉴权；对任何网站实施自动化高频请求、压测或干扰服务；未经权利人许可公开传播、二次销售受保护内容；以及其他任何违法用途。所有功能均需用户主动操作触发。",
        "本地化与无监控" to "零统计 SDK、零广告 SDK、零开发者云端服务器；所有本地库索引、标签、文稿缓存、NAS 凭证与 AI API Key 均仅保存在用户设备本地（敏感凭证经系统 Keystore 加密），开发者不具备远程审查或干预用户设备的能力。",
        "按原样提供（AS IS）与免责" to "依据 GPL-3.0 开源许可协议，本软件按“原样”提供，不附带任何明示或默示担保（包括但不限于适销性、特定用途适用性及不侵权担保）。开发者不对因使用或无法使用本软件、或因第三方服务（AI 接口、语音转写、视觉理解、NAS/WebDAV 等）变化及故障导致的任何直接或间接损失承担责任。AI 生成摘要与画面分析仅供参考，请以原内容为准。",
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
                Text("使用指南", color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 章节 1：纯净浏览与基础保存
                item {
                    GuideSectionCard("1. 纯净浏览与基础保存", ch1, { ch1 = !ch1 }) {
                        GuideBullet("在「浏览」页输入网址或打开常用站点快捷方式。")
                        GuideBullet("右上角「盾牌」按需开关：广告与追踪过滤、App 唤起与跳转拦截、弹窗遮罩清理（默认开启，可对单个站点放行）。")
                        GuideBullet("打开含公开可播放音视频的页面后自动识别当前页面媒体资源（存在预加载流时优先标注当前主视频）。")
                        GuideBullet("进入「已识别媒体」预览或保存至本地「库」；部分站点需携带网页请求头播放，建议保存后在「库」内离线观看。")
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("去浏览页", filled = true) { onClose(); onGoBrowse() }
                            PillButton("查看隐私拦截设置") { onClose(); onOpenSettings() }
                        }
                    }
                }

                // 章节 2：媒体库、本地导入与逐字稿
                item {
                    GuideSectionCard("2. 媒体库、本地导入与逐字稿", ch2, { ch2 = !ch2 }) {
                        GuideBullet("分类与导入：支持 全部 / 视频 / 音频 / 收藏 / 标签 筛选；除「库」页右上角「+」导入本地音视频或录音外，也支持在手机录音机、文件管理器或聊天软件里点「分享 → 澄镜」直接入库。")
                        GuideBullet("作品管理：点作品卡片右上「…」可收藏、改标签、提取无损音频 (.m4a)、外部打开、分享、推送 NAS 或移出库；本地录音或视频提炼时可切换「会议纪要 / 灵感速记 / 学习要点」三种风格。")
                        GuideBullet("安全承诺：「移出库」仅移除本软件内的索引记录，不会删除手机相册或自选目录中的原文件。")
                        GuideBullet("逐字稿全文搜索：搜索框同步检索已缓存文稿，命中后显示对应片段和时间戳（如 02:14），点击直接跳到该秒数播放。")
                        GuideBullet("多作品对比提炼：长按卡片或点顶栏「多选」选中 2–5 个作品，点「AI 对比提炼」，带齐标题与已缓存文稿跳转「AI 指令」输出核心差异与合并清单。")
                        Spacer(Modifier.height(6.dp))
                        PillButton("前往媒体库", filled = true) { onClose(); onGoLibrary() }
                    }
                }

                // 章节 3：免费 AI、摘要与看画面问答
                item {
                    GuideSectionCard("3. 免费 AI、摘要与看画面问答", ch3, { ch3 = !ch3 }) {
                        Text(
                            "说明：本软件不内置云端 AI，不代收模型费用。API Key 仅加密保存在本机 Keystore 中，直连你自选的服务商。",
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        GuideBullet("方案 A（免费组合）：对话模型用智谱 glm-4.5-flash（https://open.bigmodel.cn/api/paas/v4），语音转写 ASR 用硅基流动 FunAudioLLM/SenseVoiceSmall（https://api.siliconflow.cn/v1），视觉模型用智谱 glm-4v-flash（以上均以平台最新免费额度政策为准）。")
                        GuideBullet("方案 B（小米 MiMo 一站式）：对话与视觉全模态统一填 mimo-v2.6-flash（Base URL 填小米 MiMo 官方 v1 地址），无字幕音频转写 ASR 填 mimo-v2.5-asr（自动走 /v1/chat/completions + input_audio 轻量 MP3 上传，无需单独换平台）。")
                        GuideBullet("重要提醒：视觉模型中的「复用上方 LLM 的地址与 API Key」仅在 LLM 与 VLM 属于同一平台时开启；跨平台请关闭复用并分别填写。")
                        GuideBullet("开始使用：播放器点「摘要 → 一键重新提炼」或「问画面」（看当前帧 / 分析整段视频），也可在「AI 指令」语音或文字直接提问。已提取文稿与摘要本地缓存，不重复扣额度。")
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("打开 LLM 申请页") {
                                onClose()
                                onOpenUrl("https://bigmodel.cn/usercenter/proj-mgmt/apikeys")
                            }
                            PillButton("一键填入 LLM 并去设置", filled = true) {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setAiBaseUrl("https://open.bigmodel.cn/api/paas/v4")
                                    container.settings.setAiModel("glm-4.5-flash")
                                }
                                context.toast("已填入智谱 LLM 预设，请粘贴 API Key 后保存")
                                onClose()
                                onOpenSettings()
                            }
                            PillButton("打开 ASR 申请页") {
                                onClose()
                                onOpenUrl("https://cloud.siliconflow.cn/account/ak")
                            }
                            PillButton("一键填入 ASR 并去设置") {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setAsrBaseUrl("https://api.siliconflow.cn/v1")
                                    container.settings.setAsrModel("FunAudioLLM/SenseVoiceSmall")
                                }
                                context.toast("已填入硅基流动 ASR 预设，请粘贴 ASR Key 后保存")
                                onClose()
                                onOpenSettings()
                            }
                            PillButton("一键填入视觉预设并去设置") {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setVlmReuseLlm(true)
                                    container.settings.setVlmBaseUrl("https://open.bigmodel.cn/api/paas/v4")
                                    container.settings.setVlmModel("glm-4v-flash")
                                }
                                context.toast("已填入 glm-4v-flash 视觉预设")
                                onClose()
                                onOpenSettings()
                            }
                        }
                    }
                }

                // 章节 4：连接家用 NAS / WebDAV
                item {
                    GuideSectionCard("4. 连接家用 NAS / WebDAV", ch4, { ch4 = !ch4 }) {
                        GuideBullet("NAS 后台打开「控制面板 → 文件服务 → 开启 WebDAV 服务」，记下 HTTP 端口（通常 5005）与设备局域网地址。")
                        GuideBullet("打开「设置 → 5. NAS 与远程推送」→ 选「WebDAV」，端点填 http://nas-ip:5005/folder（http:// 后无空格；私网支持 HTTP，公网强制 HTTPS）。")
                        GuideBullet("分别填「用户名」与「密码」（默认掩码，小眼睛核对），建议开启「仅 Wi-Fi 推送」。")
                        GuideBullet("点「测试连接」：200/207 成功；401/403 账号密码或权限有误；404 请核对目标文件夹是否已创建、路径拼写与大小写是否正确（末尾有无斜杠均可）；405 请确认端口为 WebDAV 服务；超时请确认手机与 NAS 在同一局域网。")
                        GuideBullet("附：Aria2 RPC（http://nas-ip:6800/jsonrpc + rpc-secret）与 Webhook（https://example.com/hook + 可选 Token）填写示例。")
                        Spacer(Modifier.height(6.dp))
                        PillButton("去配置 NAS 推送", filled = true) { onClose(); onOpenSettings() }
                    }
                }

                // 章节 6：常见问题与排错速查
                item {
                    GuideSectionCard("5. 常见问题与排错速查", chFaq, { chFaq = !chFaq }) {
                        FaqItem("预览画面黑屏但进度条在走？", "部分站点需携带网页请求头或编码不支持在线直播，请先保存至本地「库」后播放。")
                        FaqItem("点「摘要」提示未检测到外挂字幕？", "部分短视频为画面硬字幕，不含外挂字幕轨；按第 3 章配置 ASR 语音转写接口后即可自动听写提炼。")
                        FaqItem("切换浅色/深色桌面图标后没立刻变化？", "Android 系统桌面刷新需要数秒，属正常现象。")
                        FaqItem("API 调用失败 / 401 / 超时？", "核对 Base URL 末尾是否多空格或斜杠、Key 是否复制完整、该模型当前是否有可用额度。")
                        FaqItem("看视频画面提示不支持视觉？", "当前模型为纯文本模型（如 deepseek-chat），请在设置中开启并填入支持视觉的 VLM 模型（如 glm-4v-flash）。")
                        FaqItem("让 AI 数视频里有几只猫 / 几个小孩，结果不准怎么办？", "视觉模式是按时间均匀抽帧分析，画面太暗、遮挡或快速晃动时可能漏数或误判；尽量拍清晰、稳镜头，或暂停在最全的画面改用「看当前帧」提问。")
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
