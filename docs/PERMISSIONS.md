# Android Permissions Audit (Siftkeep)

This document lists **every** permission declared in `app/src/main/AndroidManifest.xml` for Siftkeep (`com.bx.xiutanmu`, v1.0.0 / `versionCode` 40), its protection level, and its exact user-facing purpose, to assist F-Droid reviewers and security-conscious users.

## Declared Permissions

| Permission | Protection Level | When Used & Exact Purpose |
| :--- | :--- | :--- |
| `android.permission.INTERNET` | Normal | Built-in browser, user-initiated public media saving, optional user-configured AI endpoints, optional user-owned NAS/WebDAV sync, and on-demand open-source model downloads in Plugin Center. |
| `android.permission.ACCESS_NETWORK_STATE` | Normal | Checks real connectivity (`NET_CAPABILITY_VALIDATED`) and Wi-Fi state so offline flows (Daily Echo, local transcription fallback, and "Wi-Fi only" NAS sync) behave accurately without hanging or misreporting errors. |
| `android.permission.USE_BIOMETRIC` | Normal | Unlocks the on-device Encrypted Vault via Android's native `BiometricPrompt` (fingerprint/face), with a salted 6-digit PIN fallback. |
| `android.permission.FOREGROUND_SERVICE` | Normal | Keeps user-initiated media downloads and background audio playback alive reliably without being killed by the OS. |
| `android.permission.FOREGROUND_SERVICE_DATA_SYNC` | Normal | Required on Android 14+ for `DownloadForegroundService` (`dataSync` type) while saving user-selected files. |
| `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Normal | Required on Android 14+ for `AudioPlaybackService` (`mediaPlayback` type) during screen-off audio playback and sleep timer sessions. |
| `android.permission.POST_NOTIFICATIONS` | Runtime (Android 13+) | Optional progress notifications for active download tasks, media playback controls, and opt-in local morning reminders (off by default). |
| `android.permission.RECORD_AUDIO` | Runtime (On-Demand) | **Never requested at launch.** Requested only when the user explicitly taps the microphone button in Siftkeep Chat for voice input. |
| `android.permission.WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`) | Runtime (Legacy API 26–28 only) | Only used on Android 8.0–9 to write user-saved files into public MediaStore folders. Completely inactive on Android 10+ (API 29+), which uses scoped MediaStore / Photo Picker / SAF. |

## High-Risk Permissions Explicitly **NOT** Requested

Siftkeep intentionally avoids all invasive permissions:
- **No** `MANAGE_EXTERNAL_STORAGE` / `READ_EXTERNAL_STORAGE` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO` / `READ_MEDIA_IMAGES` (imports use Android's system file picker / Photo Picker / Share Intent for single user-selected URIs only).
- **No** `SYSTEM_ALERT_WINDOW` (the floating companion orb lives strictly inside the app window).
- **No** `REQUEST_INSTALL_PACKAGES` (no in-app APK self-updater).
- **No** Location, Contacts, Camera, Phone State, SMS, Call Log, or Advertising ID permissions.
