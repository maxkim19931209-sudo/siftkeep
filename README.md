# 澄镜 · Siftkeep

> **模型是租的，记忆是你的。**  
> 纯净无广告、零统计、零中心服务器的开源 Android 本地媒体库与 AI 工作台（GPL-3.0）。

[English README](README_EN.md) · [更新日志](CHANGELOG.md) · [插件清单](app/src/main/assets/plugins.json)

---

## 核心理念

- **完全归你所有**：所有本地库索引、笔记、转写文稿、AI 记忆、播放进度与加密凭证均仅保存在你的设备上，零开发者云端服务器、零统计 SDK、零广告 SDK。
- **跨模型零失忆**：本地 SQLite 独立维护 `ai_memories` 长期记忆层（偏好 / 规则 / 纠错），切换 DeepSeek、小米 MiMo、Gemini 或本地模型均自动生效，支持 Markdown/JSON 导出与一键 NAS WebDAV 备份恢复。
- **物理级隐私隔离**：独立本地加密保险箱（Android Keystore + 流式分块 `AES-256-GCM` + `BiometricPrompt` / 6 位 PBKDF2 PIN + 全程 `FLAG_SECURE` 防截屏），绝不进入系统相册、FTS 索引、AI 工具检索、记忆层或续播光标。
- **光学极简双模式**：素白（Chalk）/ 曜黑（Obsidian）纯黑白灰设计系统，等宽数字（`tnum`），暗房沉浸播放器与居中呼吸律动微光续播光标。

---

## 界面预览（截图位）

| 浏览与净化 | 本地媒体库 | 暗房连播 | AI 工作台与记忆 | 本地加密保险箱 |
| :---: | :---: | :---: | :---: | :---: |
| `docs/screenshots/browse.png` | `docs/screenshots/library.png` | `docs/screenshots/player.png` | `docs/screenshots/ai.png` | `docs/screenshots/vault.png` |

---

## 三大插件矩阵（零中心服务器成本）

主包严控体积，不内嵌任何体积庞大的离线大模型；所有插件通过仓库静态清单 `plugins.json` 按需直连官方源或国内镜像下载，流式校验 `SHA-256` 后启用，并内置本机 RAM/存储硬件自检自动分级推荐：

| 分类 | 代表插件 / 能力 | 运行条件 | 说明 |
| :--- | :--- | :--- | :--- |
| **确定性「双手」工具**（内置零 Token） | 播单 DJ、本机 FFmpeg 剪辑手（含视频转带图步骤卡）、去重与坏件修复官、NAS 自动归档规则引擎、网页去噪阅读卡 | 2 GB+ RAM（内置开关即用） | 零 Token 成本、纯离线确定性执行，NAS 归档硬隔离跳过保险箱 |
| **端侧离线 AI 插件**（按 RAM 分级） | **6–8 GB**：Whisper Tiny 转写、Sherpa-ONNX 拟真中文 TTS、离线 OCR、轻量 Embedding、1.5B–3B 量化小模型<br>**12 GB+**：2B–4B VLM 看画面、轻量人声降噪、4B–7B 中量大脑<br>**16–24 GB**：8B–14B 顶配端侧大脑 | 6 GB / 12 GB / 16 GB+ RAM | 直连 Hugging Face / GitHub Releases / 国内镜像，SHA-256 校验，一键卸载清盘 |
| **云端生态扩展（BYOK）** | OpenAI 兼容 LLM/ASR/VLM、Fish Audio 原生 TTS、Gemini 原生全模态扩展位（整段音视频直吞、百万上下文对账、Structured Output、Search Grounding、Context Caching） | 自带 API Key | API Key 经 Android Keystore AES-256-GCM 加密存本机 |

---

## BYOK 快速配置指南

1. 打开 **我的 → 设置 → 6. AI 服务配置**。
2. **对话大脑（LLM）**：填写任意 OpenAI 兼容服务商的 `Base URL`、`Model` 与 `API Key`（例如 DeepSeek、硅基流动、智谱或局域网 Ollama）。
3. **语音转写（ASR，可选）**：支持 OpenAI `/v1/audio/transcriptions` 或小米 MiMo（`mimo-v2.5-asr`），用于为无外挂字幕的视频自动听写带时间戳逐字稿。
4. **视觉理解（VLM，可选）**：用于「看视频画面问答」，支持复用上方 LLM 地址或单独配置视觉模型。
5. **情感语音（TTS，可选）**：默认使用系统本地语音，也可配置 OpenAI 兼容语音或 Fish Audio（`https://api.fish.audio`），失败时自动回落本地语音并给出脱敏诊断。
6. **NAS / WebDAV（可选）**：支持 Webhook / Aria2 RPC / WebDAV（私网支持 HTTP，公网强制 HTTPS），可用于媒体推送、规则归档与 AI 记忆一键备份恢复。

---

## 隐私与合规边界

- **零高危权限**：不申请 `REQUEST_INSTALL_PACKAGES`、`MANAGE_EXTERNAL_STORAGE`、`READ_MEDIA_AUDIO`、`SYSTEM_ALERT_WINDOW`。
- **不信任用户 CA 证书**：遵循 Android 默认网络安全配置。
- **双层 AI 安全边界**：AI 仅在用户主动发起时协助操作内置浏览器公开网页或处理用户主动存入本地「库」内的文件；绝不扫描手机其他目录、相册全盘、其他应用数据、短信或通讯录；绝不触碰受 DRM/付费墙/加密保护的内容；绝不读取加密保险箱。
- **不误删原文件**：「库」页移除记录默认仅删本地索引，绝不静默删除相册原件；所有删除、移入/移出保险箱操作均须用户明确确认。

---

## 下载安装（GitHub Releases）

- **普通安卓手机请下载 `Siftkeep-v1.0.0-arm64.apk`（`arm64-v8a`，约 60 MB）**；
- 老旧 32 位设备可选 `armeabi-v7a`，模拟器/平板 x86 设备可选 `x86_64`；
- 如不确定机型架构，也可下载通用包 `Siftkeep-v1.0.0-universal.apk`。

---

## 从源码构建

需要 JDK 17 与 Android SDK（`compileSdk 35` / `minSdk 26`）：

```bash
# 运行全部单元测试
./gradlew testFullGithubDebugUnitTest

# 构建 Release 分包（arm64-v8a / armeabi-v7a / x86_64 / universal）
./gradlew assembleFullGithubRelease
```

---

## 开源许可

本项目依据 **GNU General Public License v3.0 (GPL-3.0)** 开源，详见 [LICENSE](LICENSE) 与 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
