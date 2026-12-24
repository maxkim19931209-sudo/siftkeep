# Siftkeep

极简、开源（**GPL-3.0**）、**独立实现**的 Android 网页浏览、离线媒体保存与本地库管理工具。

- 技术栈：Kotlin · Jetpack Compose（Material 3）· Coroutines/Flow · OkHttp · Room · DataStore
- 平台要求：`minSdk 26` / `targetSdk 35` / JDK 17
- 视觉规范：纯黑白灰三段主题（跟随系统 / 素白 Chalk / 曜黑 Obsidian），零高饱和强调色，支持中英文双语

## 安全与隐私承诺

- **零统计、零广告 SDK**：不集成任何第三方统计、崩溃上报或广告 SDK。
- **零高危权限**：绝不申请 `REQUEST_INSTALL_PACKAGES`、`MANAGE_EXTERNAL_STORAGE`、`READ_MEDIA_AUDIO`、`SYSTEM_ALERT_WINDOW`。
- **不信任用户 CA**：`network_security_config.xml` 仅信任系统 CA。
- **不绕过 DRM 或 VIP**：检测到加密流仅标注「含加密标记，不支持下载」，不做任何解密或会员绕过；不调用任何第三方闭源解析站私有接口。
- **数据归属用户**：「库」内移出记录仅删除应用内索引，绝不误删系统相册或自定义目录中的原文件。

## 核心能力（v0.6.5）

- **纯净盾牌**：广告与追踪 / App 唤起与跳转 / 弹窗遮罩三分类实时计数与独立开关、点击计数展开本页过滤域名明细、单站放行并刷新、自定义黑白名单、本地纯声明式规则导入与校验更新。
- **轻量浏览器**：多标签与无痕标签、按站点隔离桌面 UA、按单站一键清 Cookie 与 WebStorage、页内查找、4×2 纯用户自定义书签（自动抓取网站图标 Favicon 与清洗标题，导入前自动本地快照备份）。
- **媒体检测与保存**：跨 CDN 镜像去重、标题自动清洗、`.m3u8` 预解析与分片合并、LIVE 直播流专用标签与同源分片去噪、前台服务断点续传、原生 `MediaExtractor + MediaMuxer` 无损提取 `.m4a`、系统分享面板半屏卡片一键保存。
- **库与原生播放器**：2 列缩略图网格、搜索/筛选/标签抽屉（搜索、换行网格、重命名/删除）/排序、长按多选、库文件自检、元数据索引 JSON 导入导出、可选生物识别锁；原生 `MediaPlayer` 支持倍速、记住进度、单条循环、熄屏纯音频续播、睡眠定时倒计时与 PiP 小窗。
- **可选扩展**：支持默认关闭的 BYOK AI 助手（本地持久化上下文、原生语音交互、选图发送与受控本机工具）以及默认折叠的 NAS 遥控（Webhook / Aria2 RPC / WebDAV，Android Keystore AES-GCM 加密凭证）。

## 构建

```bash
./gradlew testFullGithubDebugUnitTest   # 单元测试
./gradlew assembleFullGithubRelease     # Release 构建（签名见 docs/SIGNING.md）
```

开源许可证见 [LICENSE](LICENSE)，变更日志见 [CHANGELOG.md](CHANGELOG.md)，第三方声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
