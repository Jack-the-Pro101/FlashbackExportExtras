pluginManagement {
    repositories {
        mavenLocal()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/")
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
        maven("https://maven.kikugie.dev/snapshots") { name = "KikuGie Snapshots" }
    }
}

plugins {
    id("dev.kikugie.stonecutter") version "0.9.6"
    id("dev.kikugie.loom-back-compat") version "0.4.3"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

stonecutter {
    create(rootProject) {
        versions(
            "1.21.1",
            "1.21.4",
            "1.21.5",
            "1.21.8",
            "1.21.10",
            "1.21.11"
        )
        versions(
            "26.1.2",
            "26.2",
            "26.3",
            "26.4"
        )
        vcsVersion = "1.21.1"
    }
}

rootProject.name = "Flashback Export Extras"
