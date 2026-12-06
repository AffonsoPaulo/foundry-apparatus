plugins {
    `java-library`
    `maven-publish`
    id("me.champeau.gradle.japicmp") version "0.4.6"
}

group = "dev.affonso.foundryapparatus"
// Lockstep with the mod (spec 004 T026a): one version, read from the same file the mod build uses.
version = Regex("""(?m)^mod\.version\s*=\s*"([^"]+)"""")
    .find(rootDir.resolve("stonecutter.properties.toml").readText())!!.groupValues[1]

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

// ----------------------------------------------------------------------------------------------
// Public API v1, declarative part (spec 004 T026a/T026b, ADR 0011): api.v1 plus the descriptor
// (core.api) and parameter-value (core.json) types its signatures reach. These packages depend on
// nothing else in :core, so the jar compiles against nothing but the JDK.
// ----------------------------------------------------------------------------------------------
val apiPackages = listOf(
    "dev/affonso/foundryapparatus/api/v1/**",
    "dev/affonso/foundryapparatus/core/api/**",
    "dev/affonso/foundryapparatus/core/json/**",
)

val apiJar = tasks.register<Jar>("apiJar") {
    group = "api"
    description = "Packages the declarative public API v1."
    archiveBaseName = "foundry-apparatus-api-v1"
    from(sourceSets.main.get().output.classesDirs) { include(apiPackages) }
    from(rootDir.parentFile.resolve("LICENSE")) { rename { "LICENSE_foundry_apparatus" } }
}

val apiSourcesJar = tasks.register<Jar>("apiSourcesJar") {
    group = "api"
    archiveBaseName = "foundry-apparatus-api-v1"
    archiveClassifier = "sources"
    from(sourceSets.main.get().allJava) { include(apiPackages) }
}

val apiJavadoc = tasks.register<Javadoc>("apiJavadoc") {
    group = "api"
    description = "Javadoc of the public API v1; broken references and malformed comments fail the build."
    source = sourceSets.main.get().allJava.matching { include(apiPackages) }
    classpath = sourceSets.main.get().compileClasspath + sourceSets.main.get().output
    setDestinationDir(layout.buildDirectory.dir("docs/api-javadoc").get().asFile)
    (options as StandardJavadocDocletOptions).apply {
        encoding = "UTF-8"
        addStringOption("Xdoclint:all,-missing", "-quiet")
        addBooleanOption("Werror", true)
    }
}

val apiJavadocJar = tasks.register<Jar>("apiJavadocJar") {
    group = "api"
    archiveBaseName = "foundry-apparatus-api-v1"
    archiveClassifier = "javadoc"
    from(apiJavadoc)
}

publishing {
    publications {
        register<MavenPublication>("apiV1") {
            artifactId = "foundry-apparatus-api-v1"
            artifact(apiJar)
            artifact(apiSourcesJar)
            artifact(apiJavadocJar)
        }
    }
    repositories {
        // Coordinates and repository are an open point (research.md §10): the URL is a property; without it the
        // artifacts go to a local folder, which the release attaches to the GitHub release.
        val url = providers.gradleProperty("foundry.api.repoUrl").orNull
        maven {
            name = "apiRepo"
            setUrl(url ?: layout.buildDirectory.dir("api-repo").get().asFile.toURI().toString())
            if (url != null) credentials(PasswordCredentials::class)
        }
    }
}

// Binary compatibility against the last published API jar, given as -Pfoundry.api.baseline=<jar>. Without a
// baseline (no API published yet) the check is skipped.
val apiBaseline = providers.gradleProperty("foundry.api.baseline")
tasks.register<me.champeau.gradle.japicmp.JapicmpTask>("apiCompat") {
    group = "api"
    description = "Fails if the public API v1 breaks binary compatibility with the baseline jar."
    val baseline: Provider<File> = apiBaseline.map<File> { File(it) } // no script reference: configuration-cache safe
    onlyIf("a baseline jar is given with -Pfoundry.api.baseline") { baseline.isPresent }
    oldClasspath.from(baseline.map<List<File>> { listOf(it) }.orElse(emptyList()))
    newClasspath.from(apiJar)
    onlyBinaryIncompatibleModified = true
    // Before 1.0.0 the API may still change (no backward compatibility yet): -Pfoundry.api.reportOnly=true writes the
    // report without failing. CI passes it while the baseline is a 0.x release.
    failOnModification = !providers.gradleProperty("foundry.api.reportOnly").map { it.toBoolean() }.getOrElse(false)
    txtOutputFile = layout.buildDirectory.file("reports/api-compat.txt")
}
