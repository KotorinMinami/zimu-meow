plugins {
    id("com.android.application")
}

android {
    namespace = "com.kotori.ytsub"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kotori.ytsub"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.5.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.18.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814") // 单元测试里用真实 org.json（android.jar 里的是桩）
}
