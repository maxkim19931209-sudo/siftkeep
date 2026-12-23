# 嗅探目 R8 规则
# OkHttp / Room / Compose / DataStore 均自带 consumer 规则，此处仅保留项目自身需要的最小规则。

# 保留行号便于崩溃定位，同时隐藏源文件名
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
