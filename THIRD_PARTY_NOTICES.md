# 第三方开源组件声明（Third-Party Notices）

本项目「澄镜 · Siftkeep」以 **GNU General Public License v3.0 (GPL-3.0)** 开源，零统计、零广告、零云端服务器。

下列第三方开源库与内置离线资源之版权与许可证均归各自作者所有。后续引入新依赖或内置公开规则快照时，须同步维护本清单。

## 运行时依赖

| 组件 | 坐标 | 许可证 | 项目主页 |
| --- | --- | --- | --- |
| Kotlin Standard Library | `org.jetbrains.kotlin:kotlin-stdlib` | Apache-2.0 | https://kotlinlang.org/ |
| kotlinx.coroutines | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines |
| AndroidX Core KTX | `androidx.core:core-ktx` | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX Activity Compose | `androidx.activity:activity-compose` | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| AndroidX Lifecycle | `androidx.lifecycle:lifecycle-*` | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| Jetpack Compose (UI / Foundation / Material 3) | `androidx.compose.*` | Apache-2.0 | https://developer.android.com/jetpack/compose |
| AndroidX Room | `androidx.room:room-runtime`, `room-ktx` | Apache-2.0 | https://developer.android.com/training/data-storage/room |
| AndroidX DataStore | `androidx.datastore:datastore-preferences` | Apache-2.0 | https://developer.android.com/topic/libraries/architecture/datastore |
| OkHttp | `com.squareup.okhttp3:okhttp` | Apache-2.0 | https://square.github.io/okhttp/ |

## 构建与测试依赖（不打入 Release APK）

| 组件 | 坐标 | 许可证 |
| --- | --- | --- |
| Android Gradle Plugin | `com.android.application` | Apache-2.0 |
| KSP (Kotlin Symbol Processing) | `com.google.devtools.ksp` | Apache-2.0 |
| JUnit 4 | `junit:junit` | EPL-1.0 |
| org.json (JVM 测试用) | `org.json:json` | The JSON License (Public Domain) |

## 内置数据与离线渲染组件声明

- `app/src/main/assets/adblock/domains.txt`：内置 15,000 条离线广告/追踪域名快照，基于公开标准源 **AdGuard DNS Filter**（https://github.com/AdguardTeam/AdGuardSDNSFilter）精简编译并自动剔除主流视频站媒体 CDN。
- `app/src/main/assets/chengjing-live-fixed.html`：离线真骨骼交互形象使用 **LobeHub Live2D Studio**（MIT License）构建并封装为纯本地离线资产，零外网请求。
