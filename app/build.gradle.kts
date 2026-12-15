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
        versionCode = 10
        versionName = "0.1.9"
    }

    /**
     * 签名：本地/CI 都能用，取决于环境变量有没有给。
     *
     * 不给 → 走默认 ~/.android/debug.keystore（本地随手编译用）。
     * 给定 → 用固定密钥签名，这样不同版本的 APK 签名一致，能直接覆盖安装。
     *
     * CI 里由 workflow 把 Secrets 里的 base64 密钥解到 /tmp/lx04.jks 再传进来。
     * 密钥文件永远不进仓库。
     */
    signingConfigs {
        getByName("debug") {
            val ksPath = System.getenv("LX04_KEYSTORE")
            if (ksPath != null && file(ksPath).exists()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("LX04_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LX04_KEY_ALIAS") ?: "lx04"
                keyPassword = System.getenv("LX04_KEY_PASSWORD")
                    ?: System.getenv("LX04_KEYSTORE_PASSWORD")
            }
        }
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
