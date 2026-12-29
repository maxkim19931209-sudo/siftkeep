English link: [English](README.md)

# 澄镜 · Siftkeep
[![Android CI](https://github.com/maxkim19931209-sudo/siftkeep/actions/workflows/android.yml/badge.svg)](https://github.com/maxkim19931209-sudo/siftkeep/actions/workflows/android.yml)

纯净、克制的本地媒体库与 AI 工作台（Android · GPL-3.0 纯开源）。

## 截图

![澄镜 · Siftkeep 截图](docs/screenshots/showcase-zh-mockup.png)

## 演示

观看 70 秒中文演示视频：


https://github.com/user-attachments/assets/9b88b629-7d74-40b2-975e-0ebec70cb04c

Siftkeep 100% 开源免费，采用 GPL-3.0。零广告、零统计 SDK、无私有服务器，且不信任用户安装的 CA 证书。将条目移出库绝不会删除你的原始文件。

联系邮箱：siftkeep@gmail.com

## 核心特性
- **干净浏览与内置规则**：14,988 条内置过滤规则，静音广告弹窗与跳转。
- **本地媒体库与智能文件夹**：统一管理视频、音频、图片、PDF、`.docx`、Markdown 与笔记；支持 SAF 智能归类、全屏看图器（双指缩放、保存到相册、移入 30 天回收站）、熄屏纯音频播放与睡眠定时。
- **沉浸阅读器与 `.meta.md` 高亮写回**：全屏阅读 `.md` / `.docx` / 步骤卡笔记，自动恢复阅读进度；支持三色高亮与批注原子写回同目录 `.meta.md`、小标题自动归属及「第 N 段」自然定位，零格式锁定。
- **纯本地离线搜索与「澄镜对话」**：离线检索标题、正文、高亮与标签（严格排除保险箱与回收站），支持本地相关推荐、带出处问答、音视频转写提炼与表格导出（CSV / XLSX）。
- **零 Key 本地模式**：无需配置 API Key 即可直接使用浏览、媒体库、阅读高亮、隐私保险箱与快捷本地工具。
- **本地加密保险箱**：AES-256-GCM 加密 + 强生物识别认证 + 防截屏与防录屏，与搜索、AI 对话、记忆及归档严格物理隔离。
- **私有备份与透明插件中心**：支持 `.skvault` 轻量元数据备份与自建 WebDAV / NAS 归档；离线模型按需下载，内置存储校验与 SHA-256 完整性验证。

## 隐私与开源承诺
- 零广告、零统计 SDK、零私有服务器，所有个人数据仅留在你的设备上。
- 仅使用公开页面与用户自备内容，遵循 DRM 保护，不规避付费墙或验证码。
- 支持 WebDAV 自行归档，删除条目默认进入 30 天回收站，移出库不删除原始文件。
- 开源协议：GPL-3.0。

## 下载与安装
- 开源发布与下载：见本仓库 [GitHub Releases](https://github.com/maxkim19931209-sudo/siftkeep/releases)（主推 `arm64-v8a`）。
- [Obtainium](https://github.com/ImranR98/Obtainium) 订阅更新：在 Obtainium 中添加仓库地址 `https://github.com/maxkim19931209-sudo/siftkeep`，即可直接追踪并安装 GitHub Releases 正式版更新。

## 反馈与联系
- 官方反馈邮箱：siftkeep@gmail.com
- 问题反馈请优先通过 GitHub Issues 提交。
从源码构建：见 [BUILDING.md](BUILDING.md)。
