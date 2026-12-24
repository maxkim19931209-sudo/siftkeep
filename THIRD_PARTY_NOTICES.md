# 第三方开源组件声明（Third-Party Notices）

本项目「嗅探目（Xiutanmu）」以 **Apache License 2.0** 开源，严格采用 Clean-Room 方式自研，不引用、不复制任何同类闭源或开源抓包/视频嗅探项目代码。

下列第三方开源库通过 Gradle 依赖引入，其版权与许可证均归各自作者所有。后续引入新依赖或内置公开规则快照时，须同步维护本清单。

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

## 内置数据声明

- `app/src/main/assets/adblock/domains.txt`：内置 15,000 条离线广告/追踪域名快照，基于公开标准源 **AdGuard DNS Filter**（https://github.com/AdguardTeam/AdGuardSDNSFilter）精简编译并自动剔除主流视频站媒体 CDN。
