# 澄镜 · Siftkeep R8 规则
# OkHttp / Room / Compose / DataStore 均自带 consumer 规则，此处仅保留项目自身需要的最小规则。

# 保留行号与注解便于崩溃定位及 WebView JS Bridge 反射调用
-keepattributes SourceFile,LineNumberTable,*Annotation*
-renamesourcefileattribute SourceFile

# 保留所有 WebView @JavascriptInterface 回调方法（防 Release 混淆导致媒体识别/封面/页面提取失效）
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# 保留 Room 实体/DAO、崩溃页与核心配置/状态模型
-keep class com.bx.xiutanmu.CrashReportActivity { *; }
-keep class com.bx.xiutanmu.core.database.** { *; }
-keep class com.bx.xiutanmu.core.settings.** { *; }

# 保留 youtubedl-android 及其反射/序列化依赖（防 R8 引发 ExceptionInInitializerError）
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keep class org.apache.commons.** { *; }
-dontwarn com.yausername.**
-dontwarn com.fasterxml.jackson.**
-dontwarn com.bx.xiutanmu.**
-dontwarn org.apache.commons.**

# pdfbox-android（PDF 文字层提取，开源 Apache-2.0）
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
-dontwarn javax.xml.stream.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
