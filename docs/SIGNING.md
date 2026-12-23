# Release 签名配置

仓库中**不保存任何密钥或密码**。签名信息只通过环境变量注入（CI 中由 GitHub Secrets 提供）。

## GitHub Secrets

| Secret | 说明 |
| --- | --- |
| `XIUTANMU_KEYSTORE_BASE64` | keystore 文件的 Base64 编码 |
| `XIUTANMU_KEYSTORE_PASSWORD` | keystore 密码 |
| `XIUTANMU_KEY_ALIAS` | 密钥别名 |
| `XIUTANMU_KEY_PASSWORD` | 密钥密码 |

生成 Base64（PowerShell）：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("xiutanmu-release.jks")) | Set-Clipboard
```

## 本地签名构建

任选一种方式：

1. 设置环境变量 `XIUTANMU_KEYSTORE_FILE`、`XIUTANMU_KEYSTORE_PASSWORD`、`XIUTANMU_KEY_ALIAS`、`XIUTANMU_KEY_PASSWORD`；
2. 在仓库根目录创建 `keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=E:/path/to/xiutanmu-release.jks
storePassword=******
keyAlias=xiutanmu
keyPassword=******
```

未配置签名时 `assembleRelease` 会产出未签名 APK；CI 发版时设置了 `XIUTANMU_REQUIRE_SIGNING=true`，缺少签名会直接失败。

> [!IMPORTANT]
> keystore 一旦用于正式发布就不能更换，否则用户无法覆盖升级。请离线备份 keystore 和密码。

## 版本号

`version.properties` 是唯一来源。打 `v*` tag 发版时，CI 会校验：

- tag 名等于 `v${VERSION_NAME}`；
- `VERSION_CODE` 严格大于上一个 `v*` tag 中的值。
