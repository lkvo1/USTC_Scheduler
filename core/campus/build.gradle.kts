// Campus account and data sources (CAS, EAMS timetable, second classroom). Pure JVM so the
// HTTP flows and parsers run as unit tests against a local fake server.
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
    implementation(project(":core:rules"))
    implementation(libs.jsoup)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Android ships org.json; bundling it into the APK would duplicate platform classes.
    compileOnly(libs.org.json)
    testImplementation(libs.org.json)
    testImplementation(libs.junit)
}
