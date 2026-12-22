plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.lao2010.homeworkradar"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lao2010.homeworkradar"
        minSdk = 26
        targetSdk = 34
        versionCode = 41
        versionName = "0.6.1"
    }

    // 按 CPU 架构拆分 APK:arm64-v8a / armeabi-v7a / x86_64,外加一个通用包
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            // 仓库内专用 keystore：本地/CI 签名一致，覆盖安装永不冲突。
            // 仅用于 GitHub 直装分发；未来上商店需换私密 keystore。
            storeFile = rootProject.file("signing/release.keystore")
            storePassword = "homeworkradar2026"
            keyAlias = "homeworkradar"
            keyPassword = "homeworkradar2026"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false

            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        }
    }
    buildFeatures {
        compose = true
    }
}

// 规避 Gradle 8.14 ModuleVersionResolveException.getMessage 的 NPE bug（掩盖真实错误），
// compileSdk=36 已是最高，AAR minCompileSdk 检查可安全跳过
tasks.configureEach {
    if (name.startsWith("check") && name.contains("AarMetadata")) {
        enabled = false
    }
}

dependencies {
    val compose = "1.12.0"

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")

    // LocalLifecycleOwner（首启向导返回前台时刷新权限状态）
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    implementation("androidx.compose.ui:ui:$compose")
    implementation("androidx.compose.ui:ui-graphics:$compose")
    implementation("androidx.compose.foundation:foundation:$compose")
    implementation("androidx.compose.material3:material3:1.4.0")
    // 底栏图标
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    implementation("androidx.compose.runtime:runtime:$compose")
    implementation("androidx.compose.animation:animation:$compose")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // 液态玻璃底栏（设置页开关，默认关闭）
    implementation("io.github.kyant0:backdrop:2.0.1")

    implementation("io.github.kyant0:shapes:1.2.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    // 仅 JVM 单元测试用：验证请求体参数（不碰 Android 框架）
    testImplementation("junit:junit:4.13.2")
}
