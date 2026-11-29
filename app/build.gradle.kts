import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

fun loadProperties(file: File): Properties = Properties().apply { if (file.isFile) file.inputStream().use { load(it) } }

// local.properties may name a file outside the repo (releaseSigning=...) holding the release
// keystore path and passwords. Without it, release builds come out unsigned as before.
val releaseSigning: Properties? = loadProperties(rootProject.file("local.properties"))
    .getProperty("releaseSigning")?.let { loadProperties(file(it)) }?.takeIf { it.getProperty("storeFile") != null }

fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "cn.edu.ustc.scheduler"
    compileSdk = 35

    defaultConfig {
        applicationId = "cn.edu.ustc.scheduler"
        minSdk = 26
        targetSdk = 35
        versionCode = 35
        versionName = "0.19.3"
        buildConfigField("String", "UPDATE_PUBLIC_KEY", quoted(providers.gradleProperty("updatePublicKey").getOrElse("")))
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            buildConfigField("String", "UPDATE_BASE_URL", quoted(providers.gradleProperty("updateBaseUrl").getOrElse("")))
        }
        debug {
            // Empty unless -PupdateDebugBaseUrl=http://127.0.0.1:<port>/ (adb reverse) is passed.
            buildConfigField("String", "UPDATE_BASE_URL", quoted(providers.gradleProperty("updateDebugBaseUrl").getOrElse("")))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    lint {
        abortOnError = true
    }
}

dependencies {
    implementation(project(":core:rules"))
    implementation(project(":core:campus"))
    implementation(project(":core:triage"))
    implementation(project(":core:mail"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:update"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    // Android ships org.json; unit tests need the real one to read and write stored rules.
    testImplementation(libs.org.json)
}
