# Siftkeep (澄镜 · Siftkeep)

[![Release](https://img.shields.io/github/v/release/maxkim19931209-sudo/siftkeep)](https://github.com/maxkim19931209-sudo/siftkeep/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%20(arm64--v8a)-green)](https://github.com/maxkim19931209-sudo/siftkeep/releases)
[![Android CI](https://github.com/maxkim19931209-sudo/siftkeep/actions/workflows/android.yml/badge.svg)](https://github.com/maxkim19931209-sudo/siftkeep/actions/workflows/android.yml)
[简体中文](README.zh-CN.md)

A calm, local-first Android media library and AI workbench (GPL-3.0, open source).

## Screenshots

![Siftkeep screenshots](docs/screenshots/showcase-en-phones-3x2.png)

## Demo

Watch the 84-second English demo:

https://github.com/user-attachments/assets/d8791dfb-482d-4b5f-8ea8-a70c137b56e1



Siftkeep is 100% open source and free under GPL-3.0. Zero ads, zero tracking SDKs, no private server, and it never trusts user-installed CA certificates. Removing an item from the library never deletes your original files.

Questions: siftkeep@gmail.com

## Highlights
- **Minimal Resource Start Page & Optional Private Session**: Single-line omnibox (DuckDuckGo / Bing / Google / Bilibili + paste link to open/download), 11 bundled official open-source presets with full-color offline icons, unlimited custom sites & JSON backup, plus opt-in Private Session with active Quiet Shield ad blocking, `FLAG_SECURE`, and full exit cleanup.
- **Auto-Classified Local Media Library & Content-Only Preview**: Automatically classifies downloads into Videos, Audio, Books, Images, and Installers (archived only, zero install permission); includes a lightweight "Content Only (No Video Saved)" path, SAF smart folders, full-screen image viewer, and a 30-day Recycle Bin with Undo.
- **Immersive Reader & Open `.meta.md` Highlights**: Read `.md`, `.docx`, and step-card notes full-screen with persistent progress, 3-color highlights, automatic heading attribution, and natural `Para N` locators written back atomically to companion `.meta.md` files (zero lock-in).
- **Unified Local Offline Search & AI Companion**: Search titles, full text, highlights, and tags offline (strictly excluding Vault and Recycle Bin), or chat with Siftkeep AI for summaries, audio transcription, cited Q&A, local related notes, and CSV/XLSX export.
- **Zero-Key Local Mode**: Core browsing, library management, reader highlights, encrypted vault, and quick local actions work out of the box with no API key required.
- **Encrypted Local Vault**: AES-256-GCM encryption with strong biometrics (`BIOMETRIC_STRONG | DEVICE_CREDENTIAL`), anti-screenshot and anti-screen-recording protection, physically isolated from search, AI chat, memory, and remote archiving.
- **Private Backup & Transparent Plugins**: Export lightweight `.skvault` metadata snapshots or archive to your own WebDAV / NAS; manage offline models on demand with storage checks and SHA-256 verification.

## Privacy & Open Source
- Zero ads, zero analytics SDKs, zero proprietary servers.
- Works only with public pages and user-provided content—respects DRM, paywalls, and captchas.
- Removing an item from your library never deletes the original file.
- License: GPL-3.0.

## Download
- Global / Open Source: See [GitHub Releases](https://github.com/maxkim19931209-sudo/siftkeep/releases) (`arm64-v8a`).
- [Obtainium](https://github.com/ImranR98/Obtainium): Add `https://github.com/maxkim19931209-sudo/siftkeep` in Obtainium to track and install updates directly from GitHub Releases.

## Contact
- Email: siftkeep@gmail.com
- Bug reports & feedback: GitHub Issues.

Building from source: see [BUILDING.md](BUILDING.md).
