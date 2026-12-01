plugins {
    alias(libs.plugins.moddevgradle)
}

// :core (pure Java, zero dependencies) is part of the mod: its classes are packaged in the mod jar and its source
// set belongs to the mod in development runs.
evaluationDependsOn(":core")
val coreMain: SourceSet = project(":core").extensions.getByType<SourceSetContainer>()["main"]

version = "${sc.properties["mod.version"]}+mc${sc.current.version}-neoforge"
group = sc.properties["mod.group"]
base.archivesName = sc.properties["mod.id"]

val requiredJava = when {
    sc.current.parsed >= "26.1" -> JavaVersion.VERSION_25
    else -> JavaVersion.VERSION_21
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":core"))
}

// Platform classes of other loaders are filtered out by path, never by versioned comments (ADR 0006).
sourceSets.main {
    java.exclude("dev/affonso/foundryapparatus/platform/fabric/**")
}

neoForge {
    version = sc.properties["deps.neo_loader"]

    mods {
        register(sc.properties["mod.id"]) {
            sourceSet(sourceSets.main.get())
            sourceSet(coreMain)
        }
    }

    runs {
        register("client") {
            gameDirectory = file("../../run/")
            client()
        }
        register("server") {
            gameDirectory = file("../../run/")
            server()
        }
    }
}

java {
    targetCompatibility = requiredJava
    sourceCompatibility = requiredJava
    toolchain {
        vendor = JvmVendorSpec.ADOPTIUM
        languageVersion = JavaLanguageVersion.of(requiredJava.majorVersion)
    }
}

tasks {
    processResources {
        val props = mapOf(
            "id" to sc.properties["mod.id"],
            "name" to sc.properties["mod.name"],
            "version" to sc.properties["mod.version"],
            "license" to sc.properties["mod.license"],
            "minecraft" to sc.properties["mod.mc_compat"],
        )
        inputs.properties(props)
        filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
        exclude("fabric.mod.json")
    }

    named("createMinecraftArtifacts") {
        dependsOn("stonecutterGenerate")
        usesService(dev.kikugie.stonecutter.controller.task.StonecutterTaskMutexService.create(gradle, name))
    }

    withType<Jar>().configureEach {
        from("../../../LICENSE") { rename { "LICENSE_foundry_apparatus" } }
    }

    named<Jar>("jar") {
        from(coreMain.output)
    }
}
