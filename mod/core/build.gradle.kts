plugins {
    `java-library`
}

group = "dev.affonso.foundryapparatus"
version = "0.1.0"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
        vendor = JvmVendorSpec.ADOPTIUM
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.encoding = "UTF-8"
}

// ----------------------------------------------------------------------------------------------
// Single sources of truth (ADR 0008): schemas/v1/diagnostics/codes.json and schemas/v1/limits.json.
// Constants are generated from the catalog and both files are bundled as resources; nothing is
// duplicated by hand in Java.
// ----------------------------------------------------------------------------------------------
val schemasDir = rootDir.parentFile.resolve("schemas/v1")
val codesJson = schemasDir.resolve("diagnostics/codes.json")
val limitsJson = schemasDir.resolve("limits.json")
val generatedJavaDir = layout.buildDirectory.dir("generated/sources/diagnosticCodes/java/main")
val generatedResourcesDir = layout.buildDirectory.dir("generated/resources/schemas")

val generateDiagnosticCodes = tasks.register("generateDiagnosticCodes") {
    group = "build"
    description = "Generates DiagnosticCodes from schemas/v1/diagnostics/codes.json."
    val input = codesJson
    val outputDir = generatedJavaDir
    inputs.file(input)
    outputs.dir(outputDir)
    doLast {
        @Suppress("UNCHECKED_CAST")
        val root = groovy.json.JsonSlurper().parse(input) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val codes = (root["codes"] as List<Map<String, Any?>>).map { it["code"] as String }.sorted()
        require(codes.size == codes.toSet().size) { "Duplicate codes in ${input.name}" }
        val body = codes.joinToString("\n") { code ->
            "    public static final String ${code.replace('-', '_')} = \"$code\";"
        }
        val source = """
            |package dev.affonso.foundryapparatus.core.validation;
            |
            |import java.util.List;
            |
            |/** Diagnostic code constants generated from schemas/v1/diagnostics/codes.json. Do not edit. */
            |public final class DiagnosticCodes {
            |
            |$body
            |
            |    /** Every code of the catalog, sorted. */
            |    public static final List<String> ALL = List.of(
            |${codes.joinToString(",\n") { "            ${it.replace('-', '_')}" }});
            |
            |    private DiagnosticCodes() {
            |    }
            |}
            |""".trimMargin()
        val target = outputDir.get().asFile.resolve("dev/affonso/foundryapparatus/core/validation/DiagnosticCodes.java")
        target.parentFile.mkdirs()
        target.writeText(source)
    }
}

val bundleSchemaResources = tasks.register<Sync>("bundleSchemaResources") {
    group = "build"
    description = "Bundles codes.json and limits.json as :core resources."
    from(codesJson) { into("foundry_apparatus/schemas/v1/diagnostics") }
    from(limitsJson) { into("foundry_apparatus/schemas/v1") }
    into(generatedResourcesDir)
}

sourceSets.main {
    java.srcDir(generateDiagnosticCodes)
    resources.srcDir(bundleSchemaResources)
}

dependencies {
    // :core ships with zero runtime dependencies; test-only libraries never reach the jar.
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.networknt.json.schema.validator)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("foundryapparatus.catalogs", rootProject.file("../schemas/v1/catalogs").absolutePath)
    // Lets repository-level tests (architecture, schemas, corpus) locate files outside the module.
    systemProperty("foundry.repoRoot", rootDir.parentFile.absolutePath)
    // ./gradlew :core:test -PcorpusWrite=true rewrites the corpus expected files (review every change by hand).
    systemProperty("foundry.corpus.write", providers.gradleProperty("corpusWrite").getOrElse("false"))
    inputs.dir(rootDir.parentFile.resolve("schemas/v1")).withPropertyName("schemas")
    // Architecture and localization tests read the mod's sources and language file.
    inputs.dir(rootDir.resolve("src/main")).withPropertyName("modSources")
}

// ----------------------------------------------------------------------------------------------
// Offline validator: ./gradlew :core:validatePack --pack <dir> [--format json|text] [--level syntax|schema|references|assets|full]
//   [--catalog <pack-catalog.json>]
//   [--environment <environment.json>] [--previous <dir>] [--datapack <dir>]
// Relative paths resolve against the mod/ folder. Exit code 1 (content errors) fails the task.
// ----------------------------------------------------------------------------------------------
abstract class ValidatePackTask : JavaExec() {
    @get:Input @get:Optional @get:Option(option = "pack", description = "Folder shaped like foundry_apparatus/")
    abstract val pack: Property<String>

    @get:Input @get:Optional @get:Option(option = "format", description = "json (default) or text")
    abstract val format: Property<String>

    @get:Input @get:Optional @get:Option(option = "level", description = "syntax, schema, references, assets or full (default)")
    abstract val level: Property<String>

    @get:Input @get:Optional @get:Option(option = "catalog", description = "pack-catalog-<target>.json exported by /foundry export-catalog")
    abstract val catalog: Property<String>

    @get:Input @get:Optional @get:Option(option = "no-vanilla-catalog", description = "Do not use the bundled vanilla catalog")
    abstract val noVanillaCatalog: Property<Boolean>

    @get:Input @get:Optional @get:Option(option = "environment", description = "environment.json of a corpus case")
    abstract val environmentFile: Property<String>

    @get:Input @get:Optional @get:Option(option = "previous", description = "Pack state of the last startup (runs a reload)")
    abstract val previous: Property<String>

    @get:Input @get:Optional @get:Option(option = "datapack", description = "Datapack overlay root containing data/")
    abstract val datapack: Property<String>

    override fun exec() {
        val cli = mutableListOf<String>()
        pack.orNull?.let { cli += listOf("--pack", it) }
        format.orNull?.let { cli += listOf("--format", it) }
        level.orNull?.let { cli += listOf("--level", it) }
        catalog.orNull?.let { cli += listOf("--catalog", it) }
        if (noVanillaCatalog.getOrElse(false)) {
            cli += "--no-vanilla-catalog"
        }
        environmentFile.orNull?.let { cli += listOf("--environment", it) }
        previous.orNull?.let { cli += listOf("--previous", it) }
        datapack.orNull?.let { cli += listOf("--datapack", it) }
        setArgs(cli)
        super.exec()
    }
}

tasks.register<ValidatePackTask>("validatePack") {
    group = "verification"
    description = "Validates a foundry_apparatus/ folder offline and prints the diagnostic report."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "dev.affonso.foundryapparatus.core.cli.ValidatePackCli"
    systemProperty("foundryapparatus.catalogs", rootProject.file("../schemas/v1/catalogs").absolutePath)
    workingDir = rootDir
}
