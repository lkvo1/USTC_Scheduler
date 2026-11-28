plugins {
    application
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
application {
    applicationName = "woke"
    mainClass.set("cn.edu.ustc.scheduler.desktop.LauncherKt")
}

dependencies {
    implementation(project(":core:rules"))
    implementation(project(":core:triage"))
    implementation(project(":core:campus"))
    implementation(project(":core:mail"))
    implementation(libs.org.json)
    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
    implementation("com.github.javakeyring:java-keyring:1.0.4")
    val system = System.getProperty("os.name").lowercase()
    val arm = System.getProperty("os.arch") in listOf("aarch64", "arm64")
    val platform = when {
        system.startsWith("windows") -> "win"
        system.startsWith("mac") -> if (arm) "mac-aarch64" else "mac"
        arm -> "linux-aarch64"
        else -> "linux"
    }
    for (module in listOf("base", "graphics", "controls", "media", "web")) {
        implementation("org.openjfx:javafx-$module:21.0.8:$platform")
    }
    testImplementation(libs.junit)
}

val web = rootProject.layout.projectDirectory.dir("web")
val npm = if (System.getProperty("os.name").startsWith("Windows")) listOf("cmd", "/d", "/c", "npm.cmd") else listOf("npm")
val installWeb by tasks.registering(Exec::class) {
    workingDir(web)
    inputs.files(web.file("package.json"), web.file("package-lock.json"))
    outputs.file(web.file("node_modules/.package-lock.json"))
    commandLine(npm + listOf("ci", "--no-audit", "--no-fund"))
}
val buildWeb by tasks.registering(Exec::class) {
    dependsOn(installWeb)
    workingDir(web)
    inputs.files(fileTree(web) { exclude("node_modules/**", "dist/**") })
    inputs.file(rootProject.file("app/src/main/res/drawable-nodpi/cloud_drive_guide.webp"))
    outputs.dir(web.dir("dist"))
    commandLine(npm + listOf("run", "build"))
}
tasks.processResources {
    dependsOn(buildWeb)
    from(web.dir("dist")) { into("site") }
}


tasks.jar {
    val metadata = groovy.json.JsonSlurper().parse(web.file("package.json").asFile) as Map<*, *>
    manifest.attributes("Implementation-Version" to metadata["version"].toString())
}
