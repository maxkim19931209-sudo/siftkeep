# 变更日志（CHANGELOG）

> 说明：以下各版本包体大小与单元测试通过数均为**项目自述（待独立复核）**。

## 0.5.2-full（versionCode 9）
- **安全**：修复「库」生物识别/锁屏验证 fail-open 假锁，改为 `KeyguardManager.createConfirmDeviceCredentialIntent` 严格 fail-closed。
- **播放器与 PiP**：按视频真实宽高居中留黑边等比渲染；进入 PiP 自动隐藏顶栏与底栏控制条并按真实宽高 clamp 比例；扩展睡眠定时（10/15/30/45/60/90 分钟 / 播完当前条自动停 / 自定义分钟）与细进度条；纯音频与嗅探支持封面图展示。
- **作者主页批量拉取**：前置短链 302 预解析（遵守 SSRF 防护），Full 版集成 `youtubedl-android`（yt-dlp + ffmpeg）作为通道 A 分页拉取公开列表元数据，并保留可见 WebView DOM 通道 B 兜底。
- **UI 与合规**：设置页去重（移除重复卡片与入口）、搜索引擎/倍速行改为横向滚动防折行、底部留足底栏避让高度、补齐导入库元数据索引 JSON；Full 版开源许可同步为 **GPL-3.0**（Lite 保留 Apache-2.0）。

## 0.5.0（versionCode 7）
- **盾牌与净化**：新增三分类实时拦截计数与独立开关（广告与追踪 / App 唤起与跳转 / 弹窗遮罩）、本页已拦域名明细、自定义黑白名单、纯声明式静态规则 SHA-256 + ECDSA 签名校验更新口，补齐海内外主流站点唤端遮罩隐藏规则。
- **浏览器**：沉浸下滑收起上下栏、默认桌面版 UA 开关、SPA 切页自动刷新嗅探、单站一键清 Cookie + WebStorage、书签导入前自动本地快照备份及合并/覆盖双模式。
- **嗅探与播放**：LIVE 直播流不再混入 `<60s` 短视频；新增下载并发/仅 Wi-Fi/自动抽轨设置项；新增原生 PiP 小窗播放。
- **库与安全**：失效文件自检标灰与一键清理、库元数据索引 JSON 导入导出、可选系统生物识别/锁屏保护「库」。
- **NAS 与双版结构**：新增默认折叠的 NAS 推送模块（Webhook / Aria2 RPC / WebDAV，Android Keystore 加密凭证，私网 HTTP / 公网强制 HTTPS）；拆分 `lite` / `full` 与 `github` / `fdroid` 构建维度；新增作者主页作品限速队列；反馈邮箱配置化。

## 0.4.0（versionCode 6）
- 过程/资产解耦：底栏改为 `浏览 | 库 | 我的`，右上角新增「下载/嗅探」角标入口与顶部完成轻提示。
- 「库」升级为 2 列缩略图网格、搜索/筛选/标签/排序与长按多选。
- 新增基于系统原生 `MediaPlayer` 的轻量播放器（倍速、记忆进度、循环、熄屏纯音频续播、睡眠定时）。
- 浏览器补完多标签、无痕标签、单站清 Cookie 与页内查找；「我的」去账号化与 5 组极简设置。

## 0.3.0（versionCode 5）
- 修复相册日期排序（显式写入 `DATE_TAKEN`/`DATE_ADDED`/`DATE_MODIFIED` + `setLastModified`）并适配 Android 10+ `RecoverableSecurityException`。
- 抖音外部打开透传请求头、正文描述标题兜底与纯净去边框模式。
- 广告拦截新增马甲站浮层杀手、单页强力净化与本地纯声明式规则导入；嗅探新增双流明文置顶/加密折叠、HTML 直链轻扫与 `LIVE` 同源分片去噪。

## 0.2.2（versionCode 4）
- 修复书签写入取消丢失与「库」内外部删文件闪退；新增跨 CDN 镜像去重、`TitleCleaner`、脱敏诊断、302 跨域 Cookie 隔离与私网 SSRF 防护。

## 0.2.1（versionCode 3）
- 排除 `.apk` 混入嗅探列表；网页顶栏地址胶囊点击弹窗；新增原生 `MediaExtractor + MediaMuxer` 无损提取 `.m4a`。

## 0.2.0（versionCode 2）
- 新增 `.m3u8` 异步预解析、三段嗅探面板、前台服务断点续传与 HLS 分片下载合并、盾牌按域名放行；补齐 Apache-2.0 LICENSE 与 `THIRD_PARTY_NOTICES.md`。

## 0.1.0（versionCode 1）
- 初始独立实现版本：极简黑白灰双模式、智能地址栏、Room 用户书签、离线广告拦截、基础直链嗅探与下载。
