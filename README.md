# 嗅探目（Xiutanmu）

极简、开源（Lite 版 **Apache-2.0**；Full 版因集成 `youtubedl-android`（yt-dlp + ffmpeg）遵循 **GPL-3.0**）、**独立实现**的 Android 网页浏览与音视频直链/HLS 嗅探工具。

- 技术栈：Kotlin · Jetpack Compose（Material 3）· Coroutines/Flow · OkHttp · Room · DataStore
- 平台要求：`minSdk 26` / `targetSdk 35` / JDK 17
- 视觉规范：纯黑白灰三段主题（跟随系统 / 纸白 / 暗房），零高饱和强调色

## 安全与隐私承诺

- **零统计、零广告 SDK**：不集成任何第三方统计、崩溃上报或广告 SDK。
- **零高危权限**：绝不申请 `REQUEST_INSTALL_PACKAGES`、`MANAGE_EXTERNAL_STORAGE`、`READ_MEDIA_AUDIO`、`SYSTEM_ALERT_WINDOW`。
- **不信任用户 CA**：`network_security_config.xml` 仅信任系统 CA。
- **不绕过 DRM 或 VIP**：检测到加密流仅标注「含加密标记，不支持下载」，不做任何解密或会员绕过；不调用任何第三方闭源解析站私有接口。
- **数据归属用户**：「库」内 `×` 与「移出库」仅删除应用内索引记录，绝不误删系统相册原文件。

## 核心能力（v0.5.0）

- **纯净盾牌**：广告与追踪 / App 唤起与跳转 / 弹窗遮罩三分类实时计数与独立开关、本页已拦域名明细、单站放行并刷新、自定义黑白名单、本地纯声明式规则导入与 SHA-256 + ECDSA 签名校验更新口。
- **轻量浏览器**：沉浸下滑收起上下栏、多标签与无痕标签、按单站一键清 Cookie 与 WebStorage、默认桌面版 UA 开关、SPA 切页自动刷新嗅探、页内查找、4×2 纯用户自定义书签（导入前自动本地快照备份）。
- **直链与 HLS 嗅探下载**：跨 CDN 镜像去重、标题自动清洗、`.m3u8` 预解析与分片合并、LIVE 直播流专用标签与同源分片去噪、前台服务断点续传、原生 `MediaExtractor + MediaMuxer` 无损提取 `.m4a`。
- **库与原生播放器**：2 列缩略图网格、搜索/筛选/自建标签/排序、长按多选、失效文件自检、元数据索引 JSON 导入导出、可选生物识别锁；原生 `MediaPlayer` 支持倍速、记住进度、单条循环、熄屏纯音频续播、睡眠定时与 PiP 小窗。
- **可选 NAS 遥控**：默认折叠，支持 Webhook / Aria2 RPC / WebDAV，Android Keystore AES-GCM 加密凭证，仅私网允许 HTTP、公网强制 HTTPS。

> 注：本仓库 README 中提及的包体体积（Lite `<= 2 MB`）与单元测试通过数均为**项目自述（待独立复核）**，请以本地或 CI 实际构建产物为准。

## 构建

```bash
./gradlew test                        # 单元测试
./gradlew assembleLiteGithubRelease   # Lite Release（签名见 docs/SIGNING.md）
./gradlew assembleFullGithubRelease   # Full Release
```

开源许可证见 [LICENSE](LICENSE)，变更日志见 [CHANGELOG.md](CHANGELOG.md)，第三方声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
