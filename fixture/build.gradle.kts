plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "cn.edu.ustc.scheduler.fixture"
    compileSdk = 35

    defaultConfig {
        applicationId = "cn.edu.ustc.scheduler.fixture"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
