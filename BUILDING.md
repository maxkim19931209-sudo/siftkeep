# Building Siftkeep from Source

## Prerequisites

- **JDK**: JDK 17 (`sourceCompatibility` / `targetCompatibility` = Java 17)
- **Android Studio**: Ladybug 2024.2+ (AGP `8.7.3`, Gradle `8.10.2`, Kotlin `2.0.21`, Android SDK 35)

## Quick Build

```bash
# Run all unit tests and assemble unsigned Release APK (arm64-v8a / universal)
./gradlew testFullGithubDebugUnitTest assembleFullGithubRelease
```

The generated APK files will be placed in:
`app/build/outputs/apk/fullGithub/release/`

## Release Signing (Optional)

This repository does **not** include any signing keystores or passwords.
To sign a release build locally, create a `keystore.properties` file in the project root (already ignored by `.gitignore`) or pass the corresponding environment variables (`XIUTANMU_KEYSTORE_FILE`, `XIUTANMU_KEYSTORE_PASSWORD`, `XIUTANMU_KEY_ALIAS`, `XIUTANMU_KEY_PASSWORD`):

```properties
storeFile=/path/to/your-release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

---

## 从源码构建（简体中文）

- **JDK**：JDK 17
- **Android Studio**：Ladybug 2024.2 及以上（AGP `8.7.3` · Gradle `8.10.2` · Kotlin `2.0.21` · Android SDK 35）

```bash
# 运行全部单元测试并构建未签名的 Release APK
./gradlew testFullGithubDebugUnitTest assembleFullGithubRelease
```

仓库不含任何签名私钥；如需自行签名正式包，请在项目根目录新建本地 `keystore.properties`（已被 `.gitignore` 排除），按上方格式填入 `storeFile`、`storePassword`、`keyAlias`、`keyPassword` 即可。
