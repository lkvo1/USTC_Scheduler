// Reading the USTC mailbox (Coremail) over IMAP: a small read-only client, MIME decoding and
// mail-text cleanup. Pure JVM so the protocol runs as unit tests against a local fake server.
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
    testImplementation(libs.junit)
}
