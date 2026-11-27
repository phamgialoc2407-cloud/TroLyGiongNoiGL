plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "vn.trolygiongnoi.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "vn.trolygiongnoi.app"
        minSdk = 26          // Android 8.0 trở lên
        targetSdk = 34
        versionCode = 2
        versionName = "0.2"
    }

    // Khóa ký cố định trong repo để mỗi lần GitHub build ra APK đều cùng chữ ký,
    // nhờ vậy cài bản mới đè lên bản cũ được (không phải gỡ app).
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Không dùng thư viện ngoài: chỉ Android SDK + Kotlin stdlib, để build nhanh và ít lỗi.
dependencies {
}
