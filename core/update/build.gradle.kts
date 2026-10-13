// In-app updates: the signed update manifest, the rules for when an update is mandatory, and
// the HTTPS client that fetches the manifest and the APK. Pure JVM so the whole flow runs as unit
// tests against a local fake server; the Android installer side lives in :app.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // Android ships org.json; bundling it into the APK would duplicate platform classes.
    compileOnly(libs.org.json)
    testImplementation(libs.org.json)
    testImplementation(libs.junit)
}
