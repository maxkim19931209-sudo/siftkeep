# Siftkeep (澄镜)

> **Models are rented. Your memory is yours.**  
> An open-source, ad-free, telemetry-free, serverless local media library & AI workbench for Android (GPL-3.0).

[简体中文 README](README.md) · [Changelog](CHANGELOG.md) · [Plugin Manifest](app/src/main/assets/plugins.json)

---

## Core Philosophy

- **100% Local Ownership**: All library indices, notes, transcripts, AI memories, playback progress, and encrypted credentials stay strictly on your device. Zero developer servers, zero analytics SDKs, zero ads.
- **Portable Cross-Model Memory**: Dedicated local SQLite `ai_memories` layer (preferences / rules / corrections) with a strict ≤800-token injection budget. Switch freely across DeepSeek, MiMo, Gemini, or local models with zero amnesia, plus Markdown/JSON export and one-tap NAS WebDAV backup/restore.
- **Hardware-Isolated Encrypted Vault**: Android Keystore master key + chunked streaming `AES-256-GCM` + `BiometricPrompt` / salted PBKDF2 6-digit PIN + strict `FLAG_SECURE`. Vault files never appear in system gallery, FTS index, AI tools, memory layer, or mini resume beacon.
- **Optical Minimalism**: Monochrome Chalk / Obsidian themes with `tabular-nums`, darkroom vertical-swipe playlist playback, and a centered breathing-glow resume beacon.

---

## Three-Tier Serverless Plugin Matrix

The main APK remains lightweight with zero bundled large models. Plugins are declared in static `plugins.json` and downloaded on demand directly from official hubs (Hugging Face / GitHub Releases) or mirrors with streaming `SHA-256` verification and automatic RAM/storage hardware checks:

- **Deterministic "Hands" Tools (Built-in, Zero Token)**: Playlist DJ, Local FFmpeg Editor (including Video-to-Illustrated Step Card PNG/Markdown), Dedup & Repair Auditor, NAS Auto-Archive Engine (hard-skips Vault), and Web Reader Card.
- **On-Device Offline AI (RAM-Tiered)**:
  - *6–8 GB*: Whisper Tiny ASR, Sherpa-ONNX TTS, Offline OCR, Lightweight Embedding, 1.5B–3B Quantized LLM.
  - *12 GB+*: 2B–4B VLM, Vocal Denoise, 4B–7B LLM.
  - *16–24 GB*: 8B–14B LLM.
- **Cloud Ecosystem (BYOK Hot-Swap)**: OpenAI-compatible LLM/ASR/VLM, native Fish Audio TTS adapter, and reserved Gemini Native Multimodal extension slot.

---

## Privacy & Compliance

- Zero high-risk permissions (`REQUEST_INSTALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_AUDIO`, `SYSTEM_ALERT_WINDOW`).
- Does not trust user-installed CA certificates.
- Never touches DRM, paywalls, or encrypted/restricted streams; never scans arbitrary device folders or third-party app data.

---

## Build from Source

Requires JDK 17 & Android SDK (`compileSdk 35` / `minSdk 26`):

```bash
./gradlew testFullGithubDebugUnitTest
./gradlew assembleFullGithubRelease
```

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE).
