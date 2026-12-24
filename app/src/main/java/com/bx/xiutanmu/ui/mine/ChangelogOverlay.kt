package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface

internal enum class ChangeKind { NEW, IMPROVE, FIX }

internal data class ChangeItem(val kind: ChangeKind, val text: String)

internal data class ReleaseNotes(
    val version: String,
    val date: String,
    val items: List<ChangeItem>,
)

internal val SIFTKEEP_CHANGELOG: List<ReleaseNotes> = listOf(
    ReleaseNotes(
        version = "v1.0.0",
        date = "2026-12-25",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "跨媒体深加工：视频离线抽关键帧对齐转写生成带图步骤卡（高清长图 / Markdown 教程）"),
            ChangeItem(ChangeKind.NEW, "跨库素材二次创作：支持 2–5 条素材按综述 / 研究报告 / 结构化大纲 / CSV 台账生成并带时间戳引用"),
            ChangeItem(ChangeKind.NEW, "零服务器成本插件中心：硬件 RAM 自检分级、5 大内置双手工具、端侧离线 AI 直连下载与 SHA-256 校验、Gemini 原生全模态扩展位"),
            ChangeItem(ChangeKind.IMPROVE, "统一 GPL-3.0 许可证与开源发版终检，新增中英文 README 与自动分包 Release 工作流"),
        ),
    ),
    ReleaseNotes(
        version = "v0.9.0",
        date = "2026-12-25",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "本地加密保险箱：Keystore + 流式分块 AES-256-GCM、生物识别/加盐 6 位 PIN、切后台自动上锁、全程防截屏且 AI 不可见"),
            ChangeItem(ChangeKind.NEW, "「模型是租的，记忆是你的」AI 记忆层：跨模型生效、≤800 tokens 注入、支持 Markdown/JSON 导出与一键 NAS WebDAV 备份恢复"),
            ChangeItem(ChangeKind.NEW, "个人技能模板（预置 4 个常用指令可增删改）与轻量本地 AI 用量看板（今日/本月/按模型分组，零上报）"),
        ),
    ),
    ReleaseNotes(
        version = "v0.8.1",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.IMPROVE, "库页顶栏瘦身为「+ / 多选 / 排序」三枚轻图标，新增独立「播单」横滑分区与多选批量加播单"),
            ChangeItem(ChangeKind.IMPROVE, "短笔记升级纸感正文预览卡（无播放三角），支持二次确认删除；居中高反差呼吸律动微光续播光标"),
            ChangeItem(ChangeKind.NEW, "AI 指令对齐双层安全边界（支持内置浏览器公开搜索与库内文件，严禁扫手机其他目录）"),
            ChangeItem(ChangeKind.NEW, "喇叭朗读新增 Markdown 清洗、Fish Audio 原生 /v1/tts 适配与脱敏诊断提示"),
            ChangeItem(ChangeKind.IMPROVE, "「关于澄镜」隐私承诺严格单行显示，合规声明补齐第 5 条 AI 处理边界"),
        ),
    ),
    ReleaseNotes(
        version = "v0.8.0",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "「滤光」视觉换骨：微冷雾纸白/暗房炭黑三层材质、封面低饱和动态情绪光、发丝进度条与 AI 纸面批注排版"),
            ChangeItem(ChangeKind.NEW, "独立播单与队列播放器：支持音视频混排、顺序/随机/列表循环/单曲循环及系统锁屏/通知栏媒体控制"),
            ChangeItem(ChangeKind.NEW, "生产力地基：通介质入库（视频/音频/图片/PDF/文档/短笔记）与 SQLite FTS4 本地全文搜索直跳秒数"),
            ChangeItem(ChangeKind.NEW, "新增「两级空间体检」与 docs/ROADMAP.md 开源路线图，WebDAV 私网白名单放行 Tailscale 100.64.0.0/10"),
        ),
    ),
    ReleaseNotes(
        version = "v0.7.0",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "支持本地音视频/录音导入（库页 + 按钮与系统分享直达），AI 提炼支持「学习要点 / 会议纪要 / 灵感速记」三种风格"),
            ChangeItem(ChangeKind.NEW, "新增「看视频画面问答」：离线智能抽帧（当前帧 / 整段均匀关键帧）+ VLM 视觉模型配置（含免费 glm-4v-flash 预设）+ 播放器「问画面」与 AI 工具 inspect_video_frames"),
            ChangeItem(ChangeKind.NEW, "新增「使用指南」（4 大章节 + 一键填入免费预设 + 6 条 FAQ）与首次安装一次性《使用须知与合规承诺》"),
            ChangeItem(ChangeKind.IMPROVE, "多帧视觉问答内置跨帧防重数与不确定性诚实约束，关于澄镜与 README 同步补齐软件级合规与责任边界声明"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.8",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "三段式视频知识库与 AI 提炼：外挂字幕 → 抽音频 + 可选 ASR 转写 → 本地 Room 缓存，支持播放器一键提炼与去 AI 追问"),
            ChangeItem(ChangeKind.NEW, "库页支持逐字稿本地全文搜索（命中直跳对应秒数播放）与多选 2–5 条视频「AI 专题对比提炼」"),
            ChangeItem(ChangeKind.NEW, "NAS / AI / ASR 敏感输入框统一默认掩码 + 小眼睛显隐开关，设置页新增折叠 ASR 语音转写配置"),
            ChangeItem(ChangeKind.FIX, "修复抖音同域流媒体平铺重复、禁止回退 SEO 通用描述标题，预览播放器增加 3 秒首帧防黑屏提示与「保存后播放」"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.7",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "重做清透冷白 / 深邃钛黑弥散底图，全站卡片、底栏与抽屉改用高不透明实底 + 0.5dp 细边消除重影"),
            ChangeItem(ChangeKind.NEW, "真正接入「APP 图标」深色钛黑 / 浅色玻璃动态切换，补齐「我的」页 16 项语义圆头图标与 3dp 细轨仪表卡"),
            ChangeItem(ChangeKind.IMPROVE, "瘦身无边框扁平开关、净化顶栏、统一首页 52dp 书签容器、库页 2 行标题与已识别媒体棱镜空态"),
            ChangeItem(ChangeKind.FIX, "升级 extract_page_links 区分创作者空间与视频列表、过滤广告链接，强化 AI 防幻觉约束与高清截图压缩"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.6",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "Design System v2.0 拟物毛玻璃：全局素白/曜黑弥散氛围底图、玻璃内描边卡片与微立体光学胶囊按钮"),
            ChangeItem(ChangeKind.NEW, "新增「澄镜仪表卡」「更新日志」与商业级「我的」分组架构，支持全局震动反馈与皮肤切换预留"),
            ChangeItem(ChangeKind.NEW, "库页升级 24dp 全出血继续观看精选卡、排序与网格/列表双视图抽屉、无封面唱片与棱镜空态插图"),
            ChangeItem(ChangeKind.IMPROVE, "全站图标统一 1.75dp 圆头线性与棱镜媒体检测图标；AI 录音态升级 7 根呼吸声波条"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.5",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.FIX, "修复已登录抖音批量保存需登录态报错，新增标准 Netscape Cookie 透传与会话内自动兜底"),
            ChangeItem(ChangeKind.NEW, "首页书签自动抓取并缓存网站真实 Favicon 图标，自动清洗冗长默认标题"),
            ChangeItem(ChangeKind.IMPROVE, "库页顶部重构为固定分类与「全部标签」搜索/管理抽屉，卡片展示自动隐藏文件后缀"),
            ChangeItem(ChangeKind.IMPROVE, "全仓文案中性合规收口，统一单一版本号与 GPL-3.0 开源协议"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.4",
        date = "2026-12-23",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "AI 指令页重做浅凹槽无边框输入栏，支持系统 Photo Picker 选图发送与自动滚底"),
            ChangeItem(ChangeKind.IMPROVE, "失败任务展示可读原因与一键重试，库内改标签支持 5 秒快捷撤销"),
            ChangeItem(ChangeKind.IMPROVE, "播放器睡眠定时实时显示剩余倒计时，AI 达步数上限可一键继续执行"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.3",
        date = "2026-12-23",
        items = listOf(
            ChangeItem(ChangeKind.FIX, "修复 B 站下载假 MP4 问题，入库前强制校验有效音视频轨并同步拉取真实封面"),
            ChangeItem(ChangeKind.FIX, "修复深色播放器顶栏图标不可见，AI 回复气泡支持长按选字与一键复制"),
            ChangeItem(ChangeKind.IMPROVE, "完善脱敏错误日志环形缓冲区与自检诊断准确率"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.2",
        date = "2026-12-22",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "AI 对话历史本地持久化、按需原生语音输入/播报与全套受控软件管家工具"),
            ChangeItem(ChangeKind.NEW, "新增只读脱敏自我体检、字幕摘要与章节跳转"),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.0",
        date = "2026-12-21",
        items = listOf(
            ChangeItem(ChangeKind.NEW, "支持跟随系统 / 素白 / 曜黑三段主题与中英文双语切换，系统分享面板半屏一键收进库"),
            ChangeItem(ChangeKind.IMPROVE, "统一底部抽屉交互、按钮降噪与统一克制触感反馈"),
        ),
    ),
)

/**
 * 「更新日志」全屏二级页（Design System v2.0 拟物毛玻璃）。
 */
@Composable
fun ChangelogOverlay(onClose: () -> Unit) {
    val p = Xiu.palette
    BackHandler { onClose() }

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
                CircleIconButton(R.drawable.ic_back, stringResource(R.string.action_close), onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.mine_changelog),
                    color = p.ink,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(SIFTKEEP_CHANGELOG, key = { it.version }) { release ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 4.dp)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = release.version,
                                color = p.ink,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(10.dp))
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .border(1.dp, p.hairline, CircleShape)
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = release.date,
                                    color = p.inkSecondary,
                                    fontSize = 11.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                        release.items.forEach { item ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                ChangeBadge(item.kind)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = item.text,
                                    color = p.ink,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeBadge(kind: ChangeKind) {
    val p = Xiu.palette
    val (labelRes, bg, fg) = when (kind) {
        ChangeKind.NEW -> Triple(R.string.changelog_badge_new, p.ink, p.onInk)
        ChangeKind.IMPROVE -> Triple(
            R.string.changelog_badge_improve,
            if (p.isDark) Color(0xFF282C34) else Color(0xFFE6E4DE),
            p.ink,
        )
        ChangeKind.FIX -> Triple(
            R.string.changelog_badge_fix,
            if (p.isDark) Color(0xFF3A2527) else Color(0xFFECE2E0),
            if (p.isDark) Color(0xFFE8C8C8) else Color(0xFF6B3A3A),
        )
    }
    Box(
        Modifier
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(XiuRadius.Badge))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(labelRes),
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}
