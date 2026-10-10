// Deciding whether a notification is a task: configurable keyword rules, a generic LLM API,
// or the Jev decision model. Pure JVM so every protocol is tested against a local fake server.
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
    api(project(":core:rules"))
    // Android ships org.json; bundling it into the APK would duplicate platform classes.
    compileOnly(libs.org.json)
    testImplementation(libs.org.json)
    testImplementation(libs.junit)
}
