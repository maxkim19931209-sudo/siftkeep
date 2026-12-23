# 嗅探目（Xiutanmu）

极简、开源（Apache-2.0）、Clean-Room 自研的 Android 网页浏览 + 直链/HLS 嗅探工具。

- Kotlin · Jetpack Compose（Material 3）· Coroutines/Flow · OkHttp · Room · DataStore
- `minSdk 26` / `targetSdk 35` / JDK 17
- 零统计 / 零广告 SDK；不内嵌 yt-dlp、ffmpeg、Python
- 不信任用户 CA；不绕过 VIP / DRM / 加密付费流；不调用任何第三方解析站私有接口

## 当前进度：M2（HLS 与防误伤体验）

| 模块 | 内容 |
| --- | --- |
| `ui/` | 黑白灰「光学极简」白天/黑夜 Token，悬浮胶囊三栏导航（浏览 / 嗅探 / 库），三段嗅探面板（视频 / 音频 / 其他与短片段） |
| `core/browser` | 单实例 WebView、长按存原图、JS 扫描降频、非手势弹窗与外跳拦截轻提示条、盾牌按域名放行并一键刷新 |
| `core/bookmarks` | 首页 4×2 用户书签：新增、删除、长按拖拽排序、置顶、改名、JSON 导入导出 |
| `core/resolver` | 地址栏 / 剪贴板 / 分享文案的链接识别 |
| `core/adblock` | `assets/adblock/domains.txt` 离线快照 + 不可变 HashSet 父域后缀匹配 + 按域名放行记忆（DataStore） |
| `core/sniffer` | 三路嗅探 + `.m3u8` 异步预解析（清晰度、时长、加密/直播标记）+ 探测并发限流 + 分片兜底 |
| `core/download` | 前台服务通知（`dataSync`）、单/多线程断点续传、`.m3u8` 分片并发下载与流式合并、进程被杀后恢复续传、写入 MediaStore 并 `scanFile()` |
| `core/audio` | 音频格式表（音频自动绕过 60 秒规则） |
| `core/database` | Room 数据库 v2（含 `MIGRATION_1_2` 平滑升级） |

## 构建

```bash
./gradlew testDebugUnitTest assembleDebug     # Debug
./gradlew assembleRelease                     # Release（签名见 docs/SIGNING.md）
```

开源许可证见 [LICENSE](LICENSE)，第三方开源组件声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，Release 签名与版本号规则见 [docs/SIGNING.md](docs/SIGNING.md)。
