import com.android.build.OutputFile
import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// ---------- 版本号：唯一来源为根目录 version.properties ----------
val versionProps = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}

// ---------- Release 签名 ----------
// 读取优先级：环境变量（CI 中由 GitHub Secrets 注入）> 本地 keystore.properties（已 gitignore）。
// 仓库内不存放任何明文密钥；缺失时 release 产物为未签名 APK。
val localKeystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: localKeystoreProps.getProperty(propName)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("XIUTANMU_KEYSTORE_FILE", "storeFile")
val releaseStorePassword = signingValue("XIUTANMU_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("XIUTANMU_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("XIUTANMU_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { !it.isNullOrBlank() } && file(releaseStoreFile!!).exists()

// CI 发版时设置 XIUTANMU_REQUIRE_SIGNING=true，签名缺失则直接失败，避免发出未签名包
if (System.getenv("XIUTANMU_REQUIRE_SIGNING") == "true" && !hasReleaseSigning) {
    throw GradleException("XIUTANMU_REQUIRE_SIGNING=true，但 release 签名环境变量缺失或 keystore 文件不存在")
}

android {
    namespace = "com.bx.xiutanmu"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bx.xiutanmu"
        minSdk = 26
        targetSdk = 35
        versionCode = versionProps.getProperty("VERSION_CODE").toInt()
        versionName = versionProps.getProperty("VERSION_NAME")
        val feedbackEmail = versionProps.getProperty("FEEDBACK_EMAIL", "siftkeep@gmail.com").trim()
        val repoUrl = versionProps.getProperty("REPO_URL", "").trim()
        buildConfigField("String", "FEEDBACK_EMAIL", "\"$feedbackEmail\"")
        buildConfigField("String", "REPO_URL", "\"$repoUrl\"")
        // 仅保留英文与简体中文资源，削减 AndroidX 带入的多语言字符串体积
        resourceConfigurations += listOf("en", "zh", "zh-rCN")
    }

    flavorDimensions += listOf("tier", "channel")
    productFlavors {
        create("lite") {
            dimension = "tier"
            buildConfigField("Boolean", "IS_FULL", "false")
        }
        create("full") {
            dimension = "tier"
            buildConfigField("Boolean", "IS_FULL", "true")
        }
        create("github") {
            dimension = "channel"
            buildConfigField("Boolean", "ALLOW_RULE_UPDATE", "true")
        }
        create("fdroid") {
            dimension = "channel"
            buildConfigField("Boolean", "ALLOW_RULE_UPDATE", "false")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = false // minSdk 26 无需 v1 JAR 签名
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // youtubedl-android 需解压原生可执行库（Python / ffmpeg）
            useLegacyPackaging = true
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.version",
                "/META-INF/**/*.kotlin_builtins",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }

    // 按 CPU 架构拆分 APK（保留通用备用包），大幅降低主流 arm64 手机安装包体积，不删减任何原生能力
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    // 规范 Release APK 输出文件名，去掉 -full / -github 等冗余后缀
    applicationVariants.all {
        if (buildType.name == "release") {
            val variantVersionName = versionName
            val isPrimaryRelease = flavorName == "fullGithub"
            outputs.all {
                val outputImpl = this as BaseVariantOutputImpl
                val abiLabel = when (outputImpl.getFilter(OutputFile.ABI)) {
                    "arm64-v8a" -> "arm64"
                    "armeabi-v7a" -> "armeabi-v7a"
                    "x86_64" -> "x86_64"
                    null -> "universal"
                    else -> outputImpl.getFilter(OutputFile.ABI)
                }
                outputImpl.outputFileName = if (isPrimaryRelease) {
                    "Siftkeep-v${variantVersionName}-${abiLabel}.apk"
                } else {
                    "Siftkeep-v${variantVersionName}-${flavorName}-${abiLabel}.apk"
                }
            }
        }
    }

    // 不在 APK 中嵌入依赖元数据块（该块经 Google 公钥加密，开源分发无需）
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    "fullImplementation"(libs.youtubedl.library)
    "fullImplementation"(libs.youtubedl.ffmpeg)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
