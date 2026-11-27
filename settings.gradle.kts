pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "USTCScheduler"

include(":app")
include(":fixture")
include(":core:rules")
include(":core:campus")
include(":core:triage")
include(":core:mail")
include(":core:designsystem")
include(":core:update")
include(":tools:update-publisher")

include(":desktop:server")
