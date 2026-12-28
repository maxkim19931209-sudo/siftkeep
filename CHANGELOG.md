# Changelog

All notable changes to Siftkeep are documented here.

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
