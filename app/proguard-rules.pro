# 嗅探目 R8 规则
# OkHttp / Room / Compose / DataStore 均自带 consumer 规则，此处仅保留项目自身需要的最小规则。

# 保留行号便于崩溃定位，同时隐藏源文件名
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留 youtubedl-android 异常与核心类名，防止报错信息被混淆成无意义的短类名（如 B3.f）
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
