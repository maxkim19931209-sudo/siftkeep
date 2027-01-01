# Changelog

All notable changes to Siftkeep are documented here.

## [1.4.0] - 2027-01-01

### English
- **Minimal Resource Start Page (`BrowseStartPage`)**: Redesigned the Browse start page with a single-line omnibox (engine dropdown for DuckDuckGo / Bing / Google / Bilibili + one-tap paste link to open or download), single-row category filters, and a crisp 4-column icon grid in uniform solid-white (Paper) / dark-titanium (Darkroom) rounded cards.
- **11 Official Full-Color Open Presets & Unlimited Customization**: Bundled 11 legal open-licensed sources offline (Archive.org Movies/Audio, Blender Open Movies, Wikimedia Commons, Standard Ebooks, Project Gutenberg, Pexels, Openverse, Free Music Archive, F-Droid, GitHub Releases) with zero third-party favicon relay; supports unlimited custom sites, custom categories, pin/reorder, JSON import/export, same-origin custom favicons (disabled in Private Session), and incognito-isolated recent visits.
- **Automatic Download Classification**: Automatically tags and files downloads by extension and MIME (`Videos`, `Audio`, `Books`, `Images`, `Installers`) with incremental `Books` and `Installers` Library filters; `.apk` files are archived strictly as regular files with zero `REQUEST_INSTALL_PACKAGES` permission, handing off non-AV files to system apps via `FileProvider`.
- **Private Session Ad-Blocking Fix**: Fixed Quiet Shield isolation in Private Session so ad/tracker, app-jump, and overlay CSS blocking remain active by default, while per-site allowlists stay memory-only and clear automatically on exit.
- **Complete In-App Changelog**: Backfilled all releases from `v1.0.1` through `v1.4.0` inside the in-app Changelog screen in both English and Simplified Chinese.

### 简体中文
- **极简资源导航页（`BrowseStartPage`）**：重做「浏览」Tab 起始页为单行万能搜索胶囊（左侧下拉切换 DuckDuckGo / Bing / Google / Bilibili，右侧一键粘贴链接打开/下载）、单行分类筛选胶囊与 4 列统一纯白/深钛灰实底圆角宫格。
- **11 个官方彩色图标预设 + 无限自定义**：离线内置 11 个合法开放授权源官方原彩图标（Archive.org 影/音、Blender、Wikimedia Commons、Standard Ebooks、Project Gutenberg、Pexels、Openverse、Free Music Archive、F-Droid、GitHub Releases），零第三方图标中转；支持无限自定义站点、自建分类、置顶排序、JSON 导入导出、同源自定义站点图标（无痕禁拉取）及无痕隔离最近访问。
- **下载按类型自动归类**：按扩展名与 MIME 自动打标签并归入子目录（个人视频 / 音频 / 书籍 / 图片 / 软件安装包），在「库」筛选条增量扩展「书籍」「安装包」；`.apk` 仅作普通文件归档保存、零 `REQUEST_INSTALL_PACKAGES` 权限，非音视频文件通过 `FileProvider` 交由系统默认应用打开。
- **修复无痕模式广告拦截失效**：补齐 `AdBlocker` 无痕内存隔离态，确保无痕会话下盾牌默认强制启用，按单站放行仅存内存、退出即清空零落盘。
- **补全应用内更新日志**：按真实发版记录倒序补齐 `v1.0.1` 至 `v1.4.0` 全部中英文更新日志条目。

## [1.3.1] - 2026-12-30

### English
- **Content-Only Light Path (No Video Saved)**: Added a lightweight preview & summary path that extracts only audio/subtitles for review or text notes without saving full video files, automatically cleaning temporary cache on completion, cancellation, or error.
- **Optional Private Session in Built-in Browser**: Added an opt-in Private Session toggle (off by default) that blocks third-party cookies, applies `FLAG_SECURE` against screenshots/recents previews, prevents silent external browser jumps, clears cache/cookies/WebStorage/history on exit, and enforces WebView remote debugging disabled in Release builds.
- **HTTP 400 & Download Reliability Fixes**: Prevented URL double encoding, forwarded required `User-Agent`/`Referer`/`Origin` headers, validated `Range` responses and rejected 0-byte segments/files, stopped retries immediately on `400`/`403`/`410` (max 2 backoff retries for recoverable errors), and masked sensitive query tokens/cookies in logs.
- **Media Response Detection & Error Layout Fixes**: Added redirect-chain handling, `application/octet-stream` magic-bytes verification, explicit HTML/JSON error-page rejection with readable reasons, and fixed orphan-character line breaks on error notices/buttons.

### 简体中文
- **轻路径「只看内容不存视频」**：新增轻量内容速览与整理路径，仅提取音频或字幕用于预览与保存文字笔记，不保存完整视频文件；任务完成、取消或失败后自动清空临时缓存。
- **内置浏览器可选「无痕会话」开关**：新增默认关闭的无痕会话开关，开启后禁用第三方 Cookie、设置 `FLAG_SECURE` 防截屏与最近任务泄露、阻止静默外跳外部浏览器，退出时自动清空缓存/Cookie/WebStorage/历史；Release 构建严格关闭 WebView 远程调试。
- **修复 HTTP 400 与下载失败问题**：修复 URL 双重编码、透传 `User-Agent`/`Referer`/`Origin` 请求头、校验 Range 响应并拒绝 0 字节分片/文件；明确客户端错误（400/403/410）立即停止重试（可恢复错误最多 2 次退避重试），并强制脱敏日志中的 Cookie/Token 参数。
- **修复「服务器未返回媒体文件」误报与孤字换行**：完善重定向链处理、兼容 `application/octet-stream` 并结合文件头魔数二次确认真实媒体、明确拦截 HTML/JSON 错误页并优化报错提示断行排版。

## [1.3.0] - 2026-12-29

### English
- **Three-Color Highlights & Open `.meta.md` Write-Back**: Highlight passages in the full-screen reader (`.md`, `.docx`, and step-card notes) with 3 gentle palettes (Amber, Sage, Slate) and optional notes. Every highlight is written atomically under a mutex lock to the companion `<filename>.meta.md` file in the same folder—zero lock-in, readable in any editor, automatically restored on reopen, and indexed by local offline search (strictly excluding Vault and Recycle Bin).
- **Consistent Heading Attribution & `Para N` Locators**: Unified all user-facing paragraph locators across the reader, annotation drawer, and local cited Q&A from `§N` to natural `Para N` (while keeping backward-compatible parsing for older `.meta.md` files), with consistent upward lookup for numbered section headings.
- **Non-Overlapping In-App Toast Capsule**: Replaced overlapping system toasts with a clean in-app floating pill with proper icon spacing and dark/light theme parity.
- **Image Viewer Enhancements**: Added "Save to Gallery" and "Move to Recycle Bin" (30-day undo/restore) directly inside `ImageViewerOverlay`'s overflow menu without disturbing list scroll position.
- **Streamlined Navigation**: Removed the redundant Footprint / Daily Echo / Story Deck module and its entries while preserving legacy SQLite tables for crash-free upgrades.

### 简体中文
- **阅读器三色高亮与 `.meta.md` 开放写回**：全屏阅读器（`.md` / `.docx` / 步骤卡笔记）支持柔和三色高亮（琥珀 / 青苔 / 烟蓝）与批注，严格在互斥锁保护下原子写回同目录 `<原件>.meta.md` 侧车文件；零格式锁定、脱离应用可直接阅读、重进自动还原，并纳入纯本地离线搜索（严格排除保险箱与回收站）。
- **小标题自动归属与「第 N 段」统一展示**：批注抽屉、高亮卡片与本地引用问答统一将面向用户的 `§N` 改为自然表达「第 N 段 / Para N」（保留对旧格式 `.meta.md` 的向后兼容解析），并修复中文多级小标题向上回溯一致性。
- **应用内不重叠轻提示胶囊**：用自适应图文间距的应用内轻提示胶囊替代易遮挡文字的系统 Toast，单行与双行均清晰可读。
- **看图器功能补齐与 30 天回收站**：在 `ImageViewerOverlay` 右上角「…」菜单新增「保存到相册」与「移入回收站」（支持 30 天内撤销与恢复），返回列表保持原滚动位置。
- **主线精简瘦身**：彻底移除冗余的「足迹 / 昨日回响 / Story Deck」模块与入口，保留历史 SQLite 表结构确保覆盖升级零崩溃。

## [1.2.0] - 2026-12-29

### English
- **Unified Local Offline Search**: Search across titles, full text (including locally indexed `.docx` content), highlights, tags, and source domains — strictly offline and excluding both Private Vault and Recycle Bin entries.
- **Persistent Reading Progress & Auto-Resume**: Automatically saves and restores reading position across long `.md`, `.docx`, and step-card notes (supporting both scrolling and paged reading modes).
- **Local Related Notes (Up to 3, Zero Network)**: Offline TF-IDF & tag/title similarity recommendations inside document readers, and automatic cross-reference attachment when triggering "Ask Siftkeep / AI Organize".
- **Image Thumbnails with EXIF Orientation**: Dedicated asynchronous thumbnail decoding across `jpg/jpeg/png/webp/gif/heic/heif/bmp/avif` with power-of-two sampling, EXIF rotation/flip correction, and support for raw paths, encoded `file://`, and SAF `content://` URIs.
- **In-App Full-Screen Image Viewer (`ImageViewerOverlay`)**: Dark immersive viewer supporting pinch-to-zoom (`1x–5x`), pan, double-tap zoom/reset, tap-to-toggle chrome, and an overflow menu for sharing or opening with external apps.
- **Reliability & Concurrency Hardening**: Verified true byte-copying on library import (originals untouched), accurate Recycle Bin availability messaging (never misreporting trashed items as deleted/moved), and hardened `BrowserSaveBridge` concurrency locking and cross-book write isolation.

### 简体中文
- **统一本地离线搜索**：支持同时检索标题、正文（含导入即建索引的 `.docx` 文档）、划线批注、标签与来源域名，纯离线运行并严格排除保险箱与回收站条目。
- **长文档阅读进度持久化与自动恢复**：覆盖 `.md`、`.docx` 与步骤卡笔记（兼容连续滚动与翻页模式），重进自动恢复上次阅读位置。
- **纯本地相关推荐（最多 3 条，零联网）**：基于离线 TF-IDF 与标签/标题相似度在阅读页推荐最多 3 条相关笔记，并在触发「问澄镜 / AI 整理」时自动关联参考上下文。
- **库内图片异步缩略图与 EXIF 方向校正**：覆盖 `jpg/jpeg/png/webp/gif/heic/heif/bmp/avif` 等常见格式，支持 2 的幂次采样防 OOM、EXIF 旋转与镜像校正，兼容裸路径、编码 `file://` 与 SAF `content://` URI。
- **应用内全屏沉浸看图器（`ImageViewerOverlay`）**：点击库内图片直接页内全屏浏览，支持双指缩放（`1x–5x`）、拖动、双击放大还原与单击显隐顶栏，「用外部应用打开」降级收进右上角更多菜单。
- **边界与并发加固**：复核库导入默认真复制独立副本并保留原件、回收站准确提示可恢复（不误报文件已删除或移动），以及 `BrowserSaveBridge` 并发互斥锁与防跨书串写加固。

## [1.1.1] - 2026-12-28

### English
- Upgraded the "New AI Memory" rule input to a scrollable multiline field so hints and long preferences stay fully visible.
- Hardened Private Vault biometrics to `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`, excluding weak 2D face unlock while keeping fingerprint/3D biometrics and device PIN intact.
- Prioritized on-device offline speech recognition in Siftkeep Chat with clearer guidance when offline voice packs are unavailable or time out.
- Linked the proactive greeting bubble context in Siftkeep Chat (including a concise list of items added in the last 24h) and made the bubble tappable to organize recent additions in one tap.
- Upgraded notes and step-card documents to a full-screen reader/editor with a two-row header, inline bold, blockquotes, and clickable timestamp pills that seek directly into linked local audio/video.
- Improved step-card synthesis with sentence-boundary splitting, anti-blanking guards, clear no-subtitle notices, and automatic transcript fallback lookup.
- Added zero-dependency `.docx` local parsing (headings, paragraphs, tables, zip-bomb guards) with in-app reading and one-tap "Ask Siftkeep / AI Organize".

### 简体中文
- 新建 AI 记忆改为多行可滚动输入框，完整展示提示语与长文本。
- 保险箱生物识别收紧为强认证（`BIOMETRIC_STRONG | DEVICE_CREDENTIAL`），排除弱 2D 人脸，保留指纹/3D 结构光与系统锁屏密码兜底。
- 澄镜对话优先使用本机离线语音识别，并优化无离线语音包或网络超时时的友好引导。
- 打通澄镜对话主动开场气泡上下文（自动附带近 24 小时新收条目精简清单），支持点击气泡一键整理近期新增。
- 笔记与步骤卡改为双层顶栏全屏独立阅读/编辑页，补齐行内加粗、引用块与可点击时间戳胶囊（支持跳本地音视频对应秒数）。
- 优化步骤卡合成防洗空保护、无字幕明确提示及自动补拉转写文本。
- 新增 `.docx` 零依赖本地解析（标题、段落、表格及防 zip bomb 保护）、页内阅读与「问澄镜 / AI 整理」入口。

## [1.1.0] - 2026-12-27

### English
- **3-Tier Seamless Saving**: Zero-tap per-book auto-append while reading serialized books, one-tap background saving for single articles with instant toast confirmation, and a Wi-Fi-only temporary media cache with a dynamic 5% free-space cap (1 GB–5 GB) and 7-day automatic cleanup.
- **Universal Site-Agnostic Chapter Observer**: Detects chapter transitions across both SPA URL updates and inner scroll containers, preserves the canonical book title, writes `.md` and companion `.meta.md` atomically in the same folder, and updates the top capsule chapter count in real time.
- **Smart Folders & Full-Screen Text Reader**: Transparent SAF-only folder rules (`ACTION_OPEN_DOCUMENT_TREE`, no `MANAGE_EXTERNAL_STORAGE`) plus a smooth full-screen `.md`/`.txt` reader with reliable reading-progress restoration.
- **30-Day Recycle Bin with Undo**: Soft-delete moves items to a 30-day Recycle Bin while keeping original files and `.meta.md` intact, with a bottom Undo bar, single-item restore, one-tap Empty Bin, and silent startup cleanup of expired entries.
- **One-Tap `.skvault` Metadata Backup & Restore**: Lightweight `.skvault` snapshots (library index, tags, reading progress, annotations, per-site folder rules, and auto-append preferences — no large media files) with schema version and SHA-256 integrity verification plus idempotent merging that never overwrites newer local records.
- **Zero-Decode EXIF Stripping Before Sharing**: Losslessly strips GPS location, camera model, timestamps, and comments at the byte level for JPEG, PNG, and WebP copies before sharing, leaving SAF originals untouched.

### 简体中文
- **三档无感收存**：支持连载小说按书零点击「边读边收」、单篇文章一触即走后台排版落盘，以及仅在 Wi-Fi 下启用的临时视频缓存（动态 5% 可用空间上限 1 GB–5 GB，7 天自动清理）。
- **全站通用翻章监听**：兼容 SPA 无刷新切章与内层滚动容器，保留权威书名不被单章标题覆盖，`.md` 与同目录可见 `.meta.md` 原子同步落盘，阅读页顶部胶囊章数实时刷新。
- **智能文件夹与全屏阅读**：基于 Android SAF 授权目录的透明按站归档规则（不申请 `MANAGE_EXTERNAL_STORAGE`），搭配流畅的全屏 `.md`/`.txt` 阅读器与稳定进度恢复。
- **30 天回收站与撤销恢复**：库内删除默认走软删除并保留原件与 `.meta.md`，底部轻提示支持一键撤销；回收站支持单条恢复、一键清空，应用启动时在后台静默清理满 30 天的过期条目与无引用副本。
- **`.skvault` 一键备份与换机恢复**：仅导出轻量元数据快照（记录索引、标签、阅读进度、划线批注、按站记忆规则与边读边收偏好），附带版本号与 SHA-256 校验，恢复采用幂等合并，不覆盖本机更新的记录。
- **分享前零解码剥离 EXIF**：分享 JPEG/PNG/WebP 图片前按字节无损移除定位、机型与拍摄时间等隐私信息，不重压缩、不损画质，绝不改动 SAF 目录里的原始图片。

## [1.0.1] - 2026-12-26

- Hardened Private Vault against screen recording across dialogs, video playback, and Android 15 screen-recording detection.
- Enabled recent-apps privacy protection and immediate screen masking on pause.
- Added a clear local-storage notice inside the Private Vault.

## [1.0.0] - Initial open-source release

First open-source release under GPL-3.0.

- 3-tab layout (Browse / Library / Mirror) with a draggable floating orb.
- 14,988 built-in filtering rules with protection days and silenced popup counter.
- Zero-Key local mode ready out of the box with quick actions.
- Mirror Spirit AI companion: library search, summaries, note saving, table export (CSV/XLSX), and health checks.
- Gentle long-audio chunked transcription and fast, interruptible voice readout with system TextToSpeech fallback.
- AES-256-GCM encrypted vault with screenshot blocking and strict AI/search/sync isolation.
- WebDAV/NAS archiving to your own endpoint.
- Persistent Download Tasks entry; swiping away notifications never deletes task records.
- Transparent Plugin Center with dynamic storage checks and SHA-256 verification.
