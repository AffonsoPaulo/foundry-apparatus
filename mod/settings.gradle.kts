pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
    }
}

// Settings plugins cannot read the version catalog; these two versions are pinned here on purpose.
plugins {
    id("dev.kikugie.stonecutter") version "0.10.1"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "foundry-apparatus"

// Pure Java 21 core: zero Minecraft or loader dependencies (ADR 0006).
include(":core")

stonecutter {
    create(rootProject) {
        /**
         * Creates `versions/{project}-{loader}` nodes that all share the single source tree in `src/`.
         * Each loader uses its own build script, `build.{loader}.gradle.kts`.
         */
        fun match(project: String, vararg loaders: String, version: String = project) {
            for (loader in loaders) version("$project-$loader", version).buildscript("build.$loader.gradle.kts")
        }

        match("1.21.1", "neoforge")
        vcsVersion = "1.21.1-neoforge"
    }
}
