plugins {
    id("com.android.application")
}

android {
    namespace = "com.lx04.panel"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lx04.panel"
        minSdk = 26          // Android 8.1，LX04 的底线
        targetSdk = 28       // 刻意压低，避开新版权限模型
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

// 故意不引入任何依赖：无 AndroidX、无第三方库。
// 纯 framework API，APK 体积 ~50KB，适配 4GB eMMC。
dependencies { }
