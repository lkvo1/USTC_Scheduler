// Desktop tool that signs update manifests (scripts/publish-update.sh runs it). Never part of the
// APK: it holds the signing side of :core:update and reads the private key from outside the repo.
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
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

// scripts/publish-update.sh runs the installDist start script directly: output relayed through
// `gradlew run` is re-encoded with the Windows code page. UTF-8 suits Git Bash, where it runs.
application {
    mainClass.set("cn.edu.ustc.scheduler.update.publisher.PublisherKt")
    applicationDefaultJvmArgs = listOf("-Dsun.stdout.encoding=UTF-8", "-Dsun.stderr.encoding=UTF-8")
}

// With `gradlew run`, relative paths in --args resolve against the repository root.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}

dependencies {
    implementation(project(":core:update"))
    implementation(libs.org.json)
    testImplementation(libs.junit)
}
