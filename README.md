# 嗅探目（Xiutanmu）

极简、开源、Clean-Room 自研的 Android 网页浏览 + 直链嗅探工具。

- Kotlin · Jetpack Compose（Material 3）· Coroutines/Flow · OkHttp · Room · DataStore
- `minSdk 26` / `targetSdk 35` / JDK 17
- 零统计 / 零广告 SDK；不内嵌 yt-dlp、ffmpeg、Python
- 不信任用户 CA；不绕过 VIP / DRM / 加密付费流；不调用任何第三方解析站私有接口

## 当前进度：M1（骨架与核心闭环）

| 模块 | 内容 |
| --- | --- |
| `ui/` | 黑白灰「光学极简」白天/黑夜 Token，悬浮胶囊三栏导航（浏览 / 嗅探 / 库） |
| `core/browser` | 单实例 WebView、长按图片保存原图到 `Pictures/Xiutanmu/` |
| `core/bookmarks` | 首页 4×2 用户书签：新增、删除、长按拖拽排序、置顶、改名、JSON 导入导出 |
| `core/resolver` | 地址栏 / 剪贴板 / 分享文案的链接识别 |
| `core/adblock` | `assets/adblock/domains.txt` 离线快照 + 不可变 HashSet 父域后缀匹配 |
| `core/sniffer` | 网络请求 + 页面媒体元素 + 网页下载三路直链嗅探 |
| `core/download` | 单/多线程（Range 分段）下载，写入 MediaStore 并 `scanFile()`；分享到外部工具 |
| `core/audio` | 音频格式表（M1 仅识别） |
| `core/database` | Room 数据库（书签、下载记录） |

## 构建

```bash
./gradlew testDebugUnitTest assembleDebug     # Debug
./gradlew assembleRelease                     # Release（签名见 docs/SIGNING.md）
```

Release 签名与版本号规则见 [docs/SIGNING.md](docs/SIGNING.md)。
