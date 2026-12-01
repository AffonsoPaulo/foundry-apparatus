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
    // Lets repository-level tests (architecture, schemas, corpus) locate files outside the module.
    systemProperty("foundry.repoRoot", rootDir.parentFile.absolutePath)
}
