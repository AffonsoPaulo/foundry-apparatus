package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.TypedEntry;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.validation.ValidationContext;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.core.validation.VocabularyValidator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Spec 004 T005b: a type from an installed mod whose extension failed is unavailable (FA-COMPAT-001), not unknown. */
class FailedExtensionValidationTest {

    private static List<String> check(String type) {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                ExtensionRegistryGovernanceTest.addon("brokenmod", r -> {
                    throw new IllegalStateException("boom");
                })));
        LoadEnvironment d = LoadEnvironment.defaults();
        ValidationContext ctx = ValidationContext.create(new LoadEnvironment(d.mcVersion(), d.platform(), Set.of("brokenmod", "othermod"),
                LoadEnvironment.BUILD_FEATURES, registry.resourceTypes(), registry.vocabulary()), DefensiveLimits.defaults());
        JsonObject o = (JsonObject) JsoncParser.parse("c.json", "{\"params\": {}}", 16).value().orElseThrow();
        new VocabularyValidator(ctx).check(new TypedEntry(Identifier.parse(type), (JsonObject) o.get("params").orElseThrow(), o.span()),
                VocabularyValidator.Kind.CONDITION, Optional.empty());
        return ctx.out().diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    private static ValidationContext context() {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                ExtensionRegistryGovernanceTest.addon("brokenmod", r -> {
                    throw new IllegalStateException("boom");
                })));
        LoadEnvironment d = LoadEnvironment.defaults();
        return ValidationContext.create(new LoadEnvironment(d.mcVersion(), d.platform(), Set.of("brokenmod", "othermod"),
                LoadEnvironment.BUILD_FEATURES, registry.resourceTypes(), registry.vocabulary()), DefensiveLimits.defaults());
    }

    private static List<String> storageOfType(String type) {
        ValidationContext ctx = context();
        String machine = "{\"schema_version\": 1, \"id\": \"mypack:tank\", \"display_name\": \"Tank\", \"carrier\": {\"type\": "
                + "\"single_block\"}, \"storages\": [{\"id\": \"mana\", \"resource_type\": \"" + type + "\", \"capacity\": 1000}]}";
        var parsed = new dev.affonso.foundryapparatus.core.validation.ApparatusValidator(ctx)
                .machine((JsonObject) JsoncParser.parse("tank.json", machine, 64).value().orElseThrow(), "machines/tank.json");
        new dev.affonso.foundryapparatus.core.validation.CrossReferenceValidator(ctx)
                .validate(parsed.stream().map(p -> p.definition()).toList(), List.of(), java.util.Map.of(), java.util.Map.of());
        return ctx.out().diagnostics().stream().filter(x -> x.location().fieldPath().contains("storages"))
                .map(ValidationDiagnostic::code).toList();
    }

    @Test
    void aStorageOfAFailedExtensionsTypeIsUnavailable() {
        assertEquals(List.of("FA-COMPAT-001"), storageOfType("brokenmod:mana"));
        assertEquals(List.of("FA-REF-001"), storageOfType("othermod:mana"));
    }

    @Test
    void aFailedExtensionsTypesAreUnavailable() {
        assertEquals(List.of("FA-COMPAT-001"), check("brokenmod:mana_full"));
    }

    @Test
    void anInstalledModThatRegisteredNothingStillGetsUnknown() {
        assertEquals(List.of("FA-REF-001"), check("othermod:mana_full"));
    }

    @Test
    void theRegistryNamesTheFailedOwners() {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                ExtensionRegistryGovernanceTest.addon("brokenmod", r -> {
                    throw new IllegalStateException("boom");
                }), ExtensionRegistryGovernanceTest.addon("oldmod", new dev.affonso.foundryapparatus.api.v1.ApiVersion(0, 1), r -> { })));
        assertEquals(Set.of("brokenmod", "oldmod"), registry.failedOwners());
        assertEquals(Set.of("brokenmod", "oldmod"), registry.resourceTypes().unavailableNamespaces());
    }
}
