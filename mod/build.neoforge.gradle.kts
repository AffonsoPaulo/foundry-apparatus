plugins {
    alias(libs.plugins.moddevgradle)
    `maven-publish`
    id("me.champeau.gradle.japicmp") version "0.4.6"
}

// :core (pure Java, zero dependencies) is part of the mod: its classes are packaged in the mod jar and its source
// set belongs to the mod in development runs.
evaluationDependsOn(":core")
val coreMain: SourceSet = project(":core").extensions.getByType<SourceSetContainer>()["main"]

version = "${sc.properties["mod.version"]}+mc${sc.current.version}-neoforge"
group = sc.properties["mod.group"]
base.archivesName = sc.properties["mod.id"]

// Bundled vanilla catalog of this game version: where it lives and its fixed date (the game version's release date).
val vanillaCatalogDir: File = rootProject.file("../schemas/v1/catalogs")
val vanillaCatalogFile: File = vanillaCatalogDir.resolve("vanilla-${sc.current.version}.json")
val vanillaCatalogDate = when (sc.current.version) {
    "1.21.1" -> "2024-08-08T00:00:00Z"
    else -> error("Add the release date of ${sc.current.version} for its vanilla catalog")
}

val requiredJava = when {
    sc.current.parsed >= "26.1" -> JavaVersion.VERSION_25
    else -> JavaVersion.VERSION_21
}

repositories {
    mavenCentral()
    // Just Enough Items (compile-only API).
    maven("https://modmaven.dev/") {
        name = "ModMaven"
        content {
            includeGroup("mezz.jei")
            includeGroup("mekanism")
        }
    }
    // Ars Nouveau and CraftTweaker (compile-only).
    maven("https://maven.ftb.dev/releases") { // FTB Chunks and its libraries, GameTest only (spec 003 T040)
        content { includeGroup("dev.ftb.mods") }
    }
    maven("https://maven.blamejared.com/") {
        name = "BlameJared"
        content {
            includeGroup("com.hollingsworth.ars_nouveau")
            includeGroup("com.blamejared.crafttweaker")
        }
    }
    // EMI (compile-only API).
    maven("https://maven.terraformersmc.com/releases/") {
        name = "TerraformersMC"
        content { includeGroup("dev.emi") }
    }
    // KubeJS and Rhino (compile-only).
    maven("https://maven.latvian.dev/releases/") {
        name = "LatvianDev"
        content { includeGroup("dev.latvian.mods") }
    }
    // Jade (compile-only), published on Modrinth's Maven.
    maven("https://api.modrinth.com/maven") {
        name = "Modrinth"
        content { includeGroup("maven.modrinth") }
    }
    // GeckoLib (compile-only, optional bridge).
    maven("https://dl.cloudsmith.io/public/geckolib3/geckolib/maven/") {
        name = "GeckoLib"
        content { includeGroup("software.bernie.geckolib") }
    }
}

/** Optional mods the GameTest server loads, from -Pfoundry.gametest.mods (comma separated); none by default. */
val gametestMods: List<String> = (findProperty("foundry.gametest.mods") as String? ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
/** Each profile has its own game directory: a world saved with optional mods' content must never reach another profile. */
val gametestDir: String = if (gametestMods.isEmpty()) "../../run/gametest/" else "../../run/gametest-${gametestMods.sorted().joinToString("-")}/"

dependencies {
    implementation(project(":core"))
    // Optional integrations: compiled against, never bundled; their code only runs when the mod is installed.
    compileOnly("mezz.jei:jei-${sc.current.version}-common-api:${sc.properties["deps.jei"]}")
    compileOnly("mezz.jei:jei-${sc.current.version}-neoforge-api:${sc.properties["deps.jei"]}")
    compileOnly("software.bernie.geckolib:geckolib-neoforge-${sc.current.version}:${sc.properties["deps.geckolib"]}") { isTransitive = false }
    // Spec 004 wave 1 (T001): every integration is compile-only and optional; nothing here is bundled or required.
    compileOnly("mekanism:Mekanism:${sc.current.version}-${sc.properties["deps.mekanism"]}:api") { isTransitive = false }
    compileOnly("com.hollingsworth.ars_nouveau:ars_nouveau-${sc.current.version}:${sc.properties["deps.ars_nouveau"]}") { isTransitive = false }
    compileOnly("dev.emi:emi-neoforge:${sc.properties["deps.emi"]}+${sc.current.version}:api") { isTransitive = false }
    compileOnly("maven.modrinth:jade:${sc.properties["deps.jade"]}+neoforge") { isTransitive = false }
    compileOnly("dev.latvian.mods:kubejs-neoforge:${sc.properties["deps.kubejs"]}") { isTransitive = false }
    compileOnly("dev.latvian.mods:rhino:${sc.properties["deps.rhino"]}") { isTransitive = false }
    compileOnly("com.blamejared.crafttweaker:CraftTweaker-neoforge-${sc.current.version}:${sc.properties["deps.crafttweaker"]}") { isTransitive = false }
}

// Platform classes of other loaders are filtered out by path, never by versioned comments (ADR 0006).
sourceSets.main {
    java.exclude("dev/affonso/foundryapparatus/platform/fabric/**")
}

// GameTests live in the shared tree (mod/src/gametest) and run only on the NeoForge target in this phase.
val gametest: SourceSet = sourceSets.create("gametest") {
    java.srcDir(rootProject.file("src/gametest/java"))
    resources.srcDir(rootProject.file("src/gametest/resources"))
    compileClasspath += sourceSets.main.get().output + coreMain.output
    runtimeClasspath += sourceSets.main.get().output + coreMain.output
}

// A stand-in addon (its own mod, fa_test_addon) that GameTests use to exercise the public extension API through real
// discovery (spec 004 T001a/T007a). Loaded only by the GameTest server; never packaged in the mod jar.
val testaddon: SourceSet = sourceSets.create("testaddon") {
    java.srcDir(rootProject.file("src/testaddon/java"))
    resources.srcDir(rootProject.file("src/testaddon/resources"))
    compileClasspath += sourceSets.main.get().output + coreMain.output
    runtimeClasspath += sourceSets.main.get().output + coreMain.output
}

dependencies {
    // GameTest profiles (spec 004 T009a): -Pfoundry.gametest.mods=mekanism loads those optional mods in the GameTest server;
    // without it the server runs with none of them, so both "mod present" and "mod absent" are tested.
    if ("mekanism" in gametestMods) {
        "gametestRuntimeOnly"("mekanism:Mekanism:${sc.current.version}-${sc.properties["deps.mekanism"]}")
    }
    "gametestCompileOnly"("mekanism:Mekanism:${sc.current.version}-${sc.properties["deps.mekanism"]}:api") { isTransitive = false }
    if ("ars_nouveau" in gametestMods) { // Ars Nouveau needs Curios and GeckoLib at runtime
        "gametestRuntimeOnly"("com.hollingsworth.ars_nouveau:ars_nouveau-${sc.current.version}:${sc.properties["deps.ars_nouveau"]}") { isTransitive = false }
        "gametestRuntimeOnly"("maven.modrinth:curios:9.6.1+${sc.current.version}") { isTransitive = false } // from the Modrinth repository above
        "gametestRuntimeOnly"("software.bernie.geckolib:geckolib-neoforge-${sc.current.version}:${sc.properties["deps.geckolib"]}") { isTransitive = false }
    }
    "gametestCompileOnly"("com.hollingsworth.ars_nouveau:ars_nouveau-${sc.current.version}:${sc.properties["deps.ars_nouveau"]}") { isTransitive = false }
    // spec 003 T040: how a claim mod treats machine logic acting as its owner (FTB Chunks, with FTB Library, FTB Teams and Architectury)
    if ("ftbchunks" in gametestMods) {
        "gametestRuntimeOnly"("dev.ftb.mods:ftb-chunks-neoforge:${sc.properties["deps.ftbchunks"]}") { isTransitive = false }
        "gametestRuntimeOnly"("dev.ftb.mods:ftb-library-neoforge:${sc.properties["deps.ftblibrary"]}") { isTransitive = false }
        "gametestRuntimeOnly"("dev.ftb.mods:ftb-teams-neoforge:${sc.properties["deps.ftbteams"]}") { isTransitive = false }
        "gametestRuntimeOnly"("maven.modrinth:architectury-api:${sc.properties["deps.architectury"]}") { isTransitive = false }
    }
    "gametestCompileOnly"("dev.ftb.mods:ftb-chunks-neoforge:${sc.properties["deps.ftbchunks"]}") { isTransitive = false }
    "gametestCompileOnly"("dev.ftb.mods:ftb-library-neoforge:${sc.properties["deps.ftblibrary"]}") { isTransitive = false }
    "gametestCompileOnly"("dev.ftb.mods:ftb-teams-neoforge:${sc.properties["deps.ftbteams"]}") { isTransitive = false }
    // spec 004 T046: Create's processing recipes read by recipe_import (Create bundles its libraries in its own jar)
    if ("create" in gametestMods) {
        "gametestRuntimeOnly"("maven.modrinth:create:${sc.properties["deps.create"]}") { isTransitive = false }
    }
    "compileOnly"("maven.modrinth:create:${sc.properties["deps.create"]}") { isTransitive = false }
    // Immersive Engineering, same reason (crusher and sawmill imports)
    if ("immersiveengineering" in gametestMods) {
        "gametestRuntimeOnly"("maven.modrinth:immersiveengineering:${sc.properties["deps.immersiveengineering"]}") { isTransitive = false }
    }
    "compileOnly"("maven.modrinth:immersiveengineering:${sc.properties["deps.immersiveengineering"]}") { isTransitive = false }
    "gametestCompileOnly"("maven.modrinth:immersiveengineering:${sc.properties["deps.immersiveengineering"]}") { isTransitive = false }
    "gametestCompileOnly"("maven.modrinth:create:${sc.properties["deps.create"]}") { isTransitive = false }
    if ("kubejs" in gametestMods) { // KubeJS needs Rhino at runtime; its scripts come from src/gametest/kubejs
        "gametestRuntimeOnly"("dev.latvian.mods:kubejs-neoforge:${sc.properties["deps.kubejs"]}") { isTransitive = false }
        "gametestRuntimeOnly"("dev.latvian.mods:rhino:${sc.properties["deps.rhino"]}") { isTransitive = false }
    }
    "gametestCompileOnly"("dev.latvian.mods:kubejs-neoforge:${sc.properties["deps.kubejs"]}") { isTransitive = false }
    "gametestCompileOnly"("dev.latvian.mods:rhino:${sc.properties["deps.rhino"]}") { isTransitive = false }
    if ("crafttweaker" in gametestMods) { // its scripts come from src/gametest/crafttweaker
        "gametestRuntimeOnly"("com.blamejared.crafttweaker:CraftTweaker-neoforge-${sc.current.version}:${sc.properties["deps.crafttweaker"]}") { isTransitive = false }
    }
    // the CraftTweaker GameTests read the typed manager's reports (spec 004 T024)
    "gametestCompileOnly"("com.blamejared.crafttweaker:CraftTweaker-neoforge-${sc.current.version}:${sc.properties["deps.crafttweaker"]}") { isTransitive = false }
}

neoForge {
    version = sc.properties["deps.neo_loader"]
    addModdingDependenciesTo(gametest)
    addModdingDependenciesTo(testaddon)

    mods {
        register(sc.properties["mod.id"]) {
            sourceSet(sourceSets.main.get())
            sourceSet(coreMain)
            sourceSet(gametest)
        }
        register("fa_test_addon") {
            sourceSet(testaddon)
        }
    }

    runs {
        register("client") {
            gameDirectory = file("../../run/")
            client()
            loadedMods = listOf(mods.getByName(sc.properties["mod.id"]!!)) // never the test addon
        }
        register("server") {
            gameDirectory = file("../../run/")
            server()
            loadedMods = listOf(mods.getByName(sc.properties["mod.id"]!!))
        }
        // ./gradlew ":1.21.1-neoforge:runGameTestServer" — runs every GameTest and exits (non-zero on failure).
        register("gameTestServer") {
            type = "gameTestServer"
            sourceSet = gametest
            gameDirectory = file(gametestDir)
            // the default profile runs every Foundry test; a profile with optional mods runs only their tests
            // (namespace foundry_apparatus_wave1): their mods send packets the mock players of the others can't take
            systemProperty("neoforge.enabledGameTestNamespaces",
                    if (gametestMods.isEmpty()) sc.properties["mod.id"]!! else "foundry_apparatus_wave1")
            systemProperty("foundryapparatus.catalogs", vanillaCatalogDir.absolutePath)
            systemProperty("foundryapparatus.gametest.mods", gametestMods.joinToString(","))
        }
        // Generation of the bundled vanilla catalog (see generateVanillaCatalog), from a clean game directory.
        register("vanillaCatalog") {
            type = "gameTestServer"
            sourceSet = gametest
            loadedMods = listOf(mods.getByName(sc.properties["mod.id"]!!))
            gameDirectory = file("../../run/vanilla-catalog/")
            systemProperty("neoforge.enabledGameTestNamespaces", "foundry_apparatus_catalog")
            systemProperty("foundryapparatus.vanillaCatalog.out", vanillaCatalogFile.absolutePath)
            systemProperty("foundryapparatus.vanillaCatalog.artifacts", layout.buildDirectory.dir("moddev/artifacts").get().asFile.absolutePath)
            systemProperty("foundryapparatus.vanillaCatalog.assetProperties",
                    layout.buildDirectory.file("moddev/minecraft_assets.properties").get().asFile.absolutePath)
            systemProperty("foundryapparatus.vanillaCatalog.generatedAt", vanillaCatalogDate)
        }
    }
}

// ./gradlew ":1.21.1-neoforge:generateVanillaCatalog" — rewrites schemas/v1/catalogs/vanilla-<mc>.json, the bundled
// catalog that validatePack uses by default (covers the minecraft namespace). The date is fixed per game version, so an
// unchanged game gives an identical file; the old file is removed first and the task fails if it was not written again.
tasks.matching { it.name == "runVanillaCatalog" }.configureEach {
    dependsOn("createMinecraftArtifacts", "downloadAssets") // the client resources jar and the asset index it reads
    val output = vanillaCatalogFile
    doFirst { output.delete() }
}
tasks.register("generateVanillaCatalog") {
    group = "foundry apparatus"
    description = "Regenerates the bundled vanilla catalog of this game version."
    dependsOn("runVanillaCatalog")
    val output = vanillaCatalogFile
    doLast {
        check(output.isFile) { "the vanilla catalog was not written: $output" }
    }
}

// The GameTest server loads the official example pack as its pack folder (<game dir>/foundry_apparatus), so the tests
// exercise exactly the documents published with the schema. A few test-only machines (namespace `fatest`, under
// src/gametest/pack) are added beside it, for cases the examples don't cover, such as every resource type at once.
val syncGameTestPack = tasks.register<Sync>("syncGameTestPack") {
    from(rootProject.file("../schemas/v1/examples/foundry_apparatus"))
    from(rootProject.file("src/gametest/pack"))
    into(file("${gametestDir}foundry_apparatus"))
}
// Datapack fixtures (machine recipes from a datapack, some broken on purpose) go to the GameTest world only, so they
// never show up in the development client or server.
val syncGameTestDatapack = tasks.register<Sync>("syncGameTestDatapack") {
    from(rootProject.file("src/gametest/datapack"))
    into(file("${gametestDir}world/datapacks"))
}
// Script fixtures for the KubeJS profile (spec 004 T024), into <game dir>/kubejs.
val syncGameTestKubeJS = tasks.register<Sync>("syncGameTestKubeJS") {
    from(rootProject.file("src/gametest/kubejs"))
    into(file("${gametestDir}kubejs"))
    preserve { include("config/**", "probe/**", "exported/**", "README.txt") }
}
// Script fixtures for the CraftTweaker profile (spec 004 T024), into <game dir>/scripts.
val syncGameTestCraftTweaker = tasks.register<Sync>("syncGameTestCraftTweaker") {
    from(rootProject.file("src/gametest/crafttweaker"))
    into(file("${gametestDir}scripts"))
}
tasks.matching { it.name == "runGameTestServer" }.configureEach {
    dependsOn(syncGameTestPack, syncGameTestDatapack)
    if ("kubejs" in gametestMods) dependsOn(syncGameTestKubeJS)
    if ("crafttweaker" in gametestMods) dependsOn(syncGameTestCraftTweaker)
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

// ----------------------------------------------------------------------------------------------
// Public API v1, Minecraft-facing part (spec 004 T026a): one jar per target, versioned with the mod.
// It needs the declarative jar (:core apiJar) at compile time; the mod jar carries both at runtime.
// ----------------------------------------------------------------------------------------------
val apiMcPackages = listOf(
    "dev/affonso/foundryapparatus/api/v1/mc/**",
    "dev/affonso/foundryapparatus/platform/neoforge/api/v1/**", // the loader's connector bindings
)
val apiMcBaseName = "foundry-apparatus-api-v1-mc"
val apiMcVersion = "${sc.properties["mod.version"]}+mc${sc.current.version}"

val apiMcJar = tasks.register<Jar>("apiMcJar") {
    group = "api"
    description = "Packages the Minecraft-facing public API v1 for this target."
    archiveBaseName = apiMcBaseName
    archiveVersion = apiMcVersion
    from(sourceSets.main.get().output.classesDirs) { include(apiMcPackages) } // the license comes with every Jar
}

val apiMcSourcesJar = tasks.register<Jar>("apiMcSourcesJar") {
    group = "api"
    archiveBaseName = apiMcBaseName
    archiveVersion = apiMcVersion
    archiveClassifier = "sources"
    from(sourceSets.main.get().allJava) { include(apiMcPackages) }
}

val apiMcJavadoc = tasks.register<Javadoc>("apiMcJavadoc") {
    group = "api"
    description = "Javadoc of the Minecraft-facing API v1; broken references and malformed comments fail the build."
    source = sourceSets.main.get().allJava.matching { include(apiMcPackages) }
    classpath = sourceSets.main.get().compileClasspath + sourceSets.main.get().output
    setDestinationDir(layout.buildDirectory.dir("docs/api-mc-javadoc").get().asFile)
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        addStringOption("Xdoclint:all,-missing", "-quiet")
        addBooleanOption("Werror", true)
    }
}

val apiMcJavadocJar = tasks.register<Jar>("apiMcJavadocJar") {
    group = "api"
    archiveBaseName = apiMcBaseName
    archiveVersion = apiMcVersion
    archiveClassifier = "javadoc"
    from(apiMcJavadoc)
}

publishing {
    publications {
        register<MavenPublication>("apiV1Mc") {
            groupId = "dev.affonso.foundryapparatus"
            artifactId = apiMcBaseName
            version = apiMcVersion
            artifact(apiMcJar)
            artifact(apiMcSourcesJar)
            artifact(apiMcJavadocJar)
            val modVersion = sc.properties["mod.version"].toString() // captured as a string: configuration-cache safe
            pom.withXml {
                // the declarative jar, same mod version
                val dep = asNode().appendNode("dependencies").appendNode("dependency")
                dep.appendNode("groupId", "dev.affonso.foundryapparatus")
                dep.appendNode("artifactId", "foundry-apparatus-api-v1")
                dep.appendNode("version", modVersion)
                dep.appendNode("scope", "compile")
            }
        }
    }
    repositories {
        // Same open point as the declarative jar (research.md §10): a property, else a local folder.
        val url = providers.gradleProperty("foundry.api.repoUrl").orNull
        maven {
            name = "apiRepo"
            setUrl(url ?: rootProject.layout.projectDirectory.dir("core/build/api-repo").asFile.toURI().toString())
            if (url != null) credentials(PasswordCredentials::class)
        }
    }
}

// The API jars are enough to build an addon (spec 004 T026a): the test addon compiles against them and the game alone,
// without the mod's own classes.
val apiAddonCompileCheck = tasks.register<JavaCompile>("apiAddonCompileCheck") {
    group = "api"
    description = "Compiles the test addon against the two public API jars and Minecraft only."
    source = testaddon.java
    val coreClasses: File = coreMain.output.classesDirs.singleFile // a plain File: configuration-cache safe
    classpath = files(sourceSets.main.get().compileClasspath.filter { it != coreClasses }) +
        files(project(":core").tasks.named("apiJar"), apiMcJar)
    destinationDirectory = layout.buildDirectory.dir("tmp/apiAddonCompileCheck")
    options.release = 21
    options.encoding = "UTF-8"
    options.compilerArgs.add("-proc:none")
}

// Binary compatibility of the -mc jar against the last release's (-Pfoundry.api.mcBaseline=<jar>), like :core:apiCompat;
// report-only with -Pfoundry.api.reportOnly=true (before 1.0.0). Skipped without a baseline.
val apiMcBaseline = providers.gradleProperty("foundry.api.mcBaseline")
tasks.register<me.champeau.gradle.japicmp.JapicmpTask>("apiMcCompat") {
    group = "api"
    description = "Fails if the Minecraft-facing API v1 breaks binary compatibility with the baseline jar."
    val baseline: Provider<File> = apiMcBaseline.map<File> { File(it) }
    onlyIf("a baseline jar is given with -Pfoundry.api.mcBaseline") { baseline.isPresent }
    // only the -mc jars are compared; the declarative jar and the game are on both classpaths as dependencies
    val deps = files(project(":core").tasks.named("apiJar")) + sourceSets.main.get().compileClasspath
    oldArchives.from(baseline.map<List<File>> { listOf(it) }.orElse(emptyList()))
    oldClasspath.from(baseline.map<List<File>> { listOf(it) }.orElse(emptyList()), deps)
    newArchives.from(apiMcJar)
    newClasspath.from(apiMcJar, deps)
    onlyBinaryIncompatibleModified = true
    failOnModification = !providers.gradleProperty("foundry.api.reportOnly").map { it.toBoolean() }.getOrElse(false)
    txtOutputFile = layout.buildDirectory.file("reports/api-mc-compat.txt")
}
