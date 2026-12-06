package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ConditionResult;
import dev.affonso.foundryapparatus.api.v1.CustomConditionFactory;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Spec 004 T007: every governance path of the registration window, FA-API-001 to FA-API-007. */
class ExtensionRegistryGovernanceTest {

    // ------------------------------------------------------------------------------------------------ helpers

    static ExtensionProvider addon(String owner, Consumer<ExtensionRegistrar> body) {
        return addon(owner, FoundryApiV1.API_VERSION, body);
    }

    static ExtensionProvider addon(String owner, ApiVersion version, Consumer<ExtensionRegistrar> body) {
        FoundryExtension extension = new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return version;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                body.accept(registrar);
            }
        };
        return new ExtensionProvider(extension, Optional.of(owner), "test." + owner + ".Extension");
    }

    static ResourceTypeDefinition type(String id) {
        Identifier identifier = Identifier.parse(id);
        ResourceTypeDescriptor descriptor = new ResourceTypeDescriptor(identifier, "points", false, true, List.of(), false, "whoever");
        ResourceStorageFactory factory = request -> null;
        ResourceCodec codec = new ResourceCodec() {
            @Override
            public int version() {
                return 1;
            }

            @Override
            public java.util.Map<String, Object> encode(ExtensionStorage storage) {
                return null;
            }

            @Override
            public boolean decode(ExtensionStorage target, java.util.Map<String, Object> contents, int version) {
                return false;
            }
        };
        return new ResourceTypeDefinition() {
            @Override
            public Identifier id() {
                return identifier;
            }

            @Override
            public ResourceTypeDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public Optional<ResourceStorageFactory> storageFactory() {
                return Optional.of(factory);
            }

            @Override
            public Optional<ResourceCodec> codec() {
                return Optional.of(codec);
            }
        };
    }

    static CustomConditionFactory condition(String id) {
        ConditionDescriptor descriptor = new ConditionDescriptor(Identifier.parse(id), List.of());
        return new CustomConditionFactory() {
            @Override
            public ConditionDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ConditionResult test(JsonObject params, dev.affonso.foundryapparatus.api.v1.MachineView machine) {
                return ConditionResult.TRUE;
            }
        };
    }

    private static ExtensionRegistry run(ExtensionProvider... addons) {
        List<ExtensionProvider> all = new ArrayList<>(List.of(addons));
        all.add(BuiltInFoundryExtension.provider());
        return ExtensionRegistry.freeze(all);
    }

    private static List<String> codes(ExtensionRegistry registry) {
        return registry.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    // ------------------------------------------------------------------------------------------------ tests

    @Test
    void aWellFormedAddonIsAcceptedAndOwnsItsIds() {
        List<RegistrationResult> results = new ArrayList<>();
        ExtensionRegistry registry = run(addon("manamod", r -> {
            results.add(r.registerResourceType(type("manamod:mana")));
            results.add(r.registerCondition(condition("manamod:mana_full")));
        }));
        assertEquals(List.of(RegistrationResult.ACCEPTED, RegistrationResult.ACCEPTED), results);
        assertTrue(registry.diagnostics().isEmpty(), registry.problems()::toString);
        Identifier mana = Identifier.parse("manamod:mana");
        assertTrue(registry.resourceTypes().find(mana).isPresent());
        assertEquals("manamod", registry.owner(mana).orElseThrow());
        // the descriptor's own owner field is never trusted
        assertEquals("manamod", registry.resourceTypes().find(mana).orElseThrow().ownerModId());
        assertTrue(registry.customCondition(Identifier.parse("manamod:mana_full")).isPresent());
        assertTrue(registry.resourceTypeDefinition(mana).flatMap(ResourceTypeDefinition::storageFactory).isPresent());
    }

    /** {@code /foundry integrations} (T027a): per third-party mod, what was accepted, refused, and whether it was switched off. */
    @Test
    void eachAddonsOutcomeIsSummarized() {
        ExtensionRegistry registry = run(
                addon("manamod", r -> {
                    r.registerResourceType(type("manamod:mana"));
                    r.registerCondition(condition("manamod:mana_full"));
                    r.registerResourceType(type("othermod:stolen"));
                }),
                addon("future", new ApiVersion(2, 0), r -> r.registerResourceType(type("future:mana"))),
                addon("broken", r -> {
                    r.registerResourceType(type("broken:mana"));
                    throw new IllegalStateException("boom");
                }));
        java.util.Map<String, ExtensionRegistry.ExtensionSummary> byMod = registry.extensionSummaries().stream()
                .collect(java.util.stream.Collectors.toMap(ExtensionRegistry.ExtensionSummary::ownerModId, x -> x));
        assertEquals(java.util.Set.of("manamod", "future", "broken"), byMod.keySet(), "Foundry's own extension is not listed");
        assertEquals(new ExtensionRegistry.ExtensionSummary("manamod", FoundryApiV1.API_VERSION.toString(), 2, 1, false), byMod.get("manamod"));
        assertTrue(byMod.get("future").failed() && byMod.get("future").accepted() == 0 && byMod.get("future").requiredApiVersion().equals("2.0"));
        assertTrue(byMod.get("broken").failed() && byMod.get("broken").accepted() == 0, byMod.get("broken")::toString);
    }

    @Test
    void fa001AnExtensionForAnotherApiMajorIsRejectedWhole() {
        ExtensionRegistry registry = run(addon("future", new ApiVersion(2, 0), r -> r.registerResourceType(type("future:mana"))),
                addon("newer", new ApiVersion(1, FoundryApiV1.API_VERSION.minor() + 1), r -> r.registerResourceType(type("newer:mana"))));
        assertEquals(List.of("FA-API-001", "FA-API-001"), codes(registry));
        assertFalse(registry.resourceTypes().find(Identifier.parse("future:mana")).isPresent());
        assertFalse(registry.resourceTypes().find(Identifier.parse("newer:mana")).isPresent());
        assertTrue(registry.diagnostics().get(0).message().contains("2.0"), registry.problems()::toString);
    }

    @Test
    void fa002AnIdOutsideTheOwnersNamespaceIsRejected() {
        AtomicReference<RegistrationResult> result = new AtomicReference<>();
        ExtensionRegistry registry = run(addon("thief", r -> result.set(r.registerResourceType(type("foundry_apparatus:energy")))));
        assertEquals(RegistrationResult.rejected("FA-API-002"), result.get());
        assertEquals(List.of("FA-API-002"), codes(registry));
        assertEquals("foundry_apparatus", registry.owner(Identifier.parse("foundry_apparatus:energy")).orElseThrow());
    }

    @Test
    void fa003ASecondRegistrationOfTheSameIdIsRejectedAndNamesBothProviders() {
        ExtensionRegistry registry = run(addon("manamod", r -> {
            r.registerCondition(condition("manamod:full"));
            r.registerCondition(condition("manamod:full"));
            r.registerResourceType(type("manamod:full")); // another kind may reuse the id
        }));
        assertEquals(List.of("FA-API-003"), codes(registry));
        assertTrue(registry.diagnostics().get(0).message().contains("test.manamod.Extension"), registry.problems()::toString);
        assertTrue(registry.resourceTypes().find(Identifier.parse("manamod:full")).isPresent());
    }

    @Test
    void fa004ARegistrarKeptPastTheWindowRefusesEverything() {
        AtomicReference<ExtensionRegistrar> kept = new AtomicReference<>();
        ExtensionRegistry registry = run(addon("late", kept::set));
        RegistrationResult result = kept.get().registerResourceType(type("late:mana"));
        kept.get().registerResourceType(type("late:mana")); // retried: still one finding
        assertEquals(RegistrationResult.rejected("FA-API-004"), result);
        assertEquals(List.of("FA-API-004"), codes(registry));
        assertFalse(registry.resourceTypes().find(Identifier.parse("late:mana")).isPresent());
    }

    @Test
    void fa005AnExtensionWithoutAKnownOwnerIsRejected() {
        ExtensionProvider orphan = new ExtensionProvider(addon("x", r -> r.registerResourceType(type("x:mana"))).extension(),
                Optional.empty(), "test.Orphan");
        ExtensionRegistry registry = run(orphan);
        assertEquals(List.of("FA-API-005"), codes(registry));
        assertTrue(registry.diagnostics().get(0).message().contains("test.Orphan"));
        assertFalse(registry.resourceTypes().find(Identifier.parse("x:mana")).isPresent());
    }

    @Test
    void fa006AThrowingExtensionLosesEverythingItStagedAndTheOthersAreUntouched() {
        ExtensionRegistry registry = run(addon("broken", r -> {
            r.registerResourceType(type("broken:mana"));
            throw new IllegalStateException("boom");
        }), addon("linkage", r -> {
            throw new NoClassDefFoundError("some/missing/Clazz");
        }), addon("fine", r -> r.registerResourceType(type("fine:mana"))));
        assertEquals(List.of("FA-API-006", "FA-API-006"), codes(registry));
        assertFalse(registry.resourceTypes().find(Identifier.parse("broken:mana")).isPresent());
        assertTrue(registry.resourceTypes().find(Identifier.parse("fine:mana")).isPresent());
        assertTrue(registry.problems().get(0).contains("boom"), registry.problems()::toString);
    }

    @Test
    void fa007MalformedRegistrationsAreRejected() {
        ResourceTypeDefinition noStorage = new ResourceTypeDefinition() {
            @Override
            public Identifier id() {
                return Identifier.parse("odd:mana");
            }

            @Override
            public ResourceTypeDescriptor descriptor() {
                return new ResourceTypeDescriptor(id(), "points", false, false, List.of(), false, "odd");
            }

            @Override
            public Optional<ResourceStorageFactory> storageFactory() {
                return Optional.empty();
            }

            @Override
            public Optional<dev.affonso.foundryapparatus.api.v1.ResourceCodec> codec() {
                return Optional.empty();
            }
        };
        ResourceTypeDefinition wrongId = new ResourceTypeDefinition() {
            final ResourceTypeDefinition base = type("odd:steam");

            @Override
            public Identifier id() {
                return Identifier.parse("odd:other");
            }

            @Override
            public ResourceTypeDescriptor descriptor() {
                return base.descriptor();
            }

            @Override
            public Optional<ResourceStorageFactory> storageFactory() {
                return base.storageFactory();
            }

            @Override
            public Optional<dev.affonso.foundryapparatus.api.v1.ResourceCodec> codec() {
                return base.codec();
            }
        };
        ExtensionRegistry registry = run(addon("odd", r -> {
            r.registerResourceType(null);
            r.registerResourceType(noStorage);
            r.registerResourceType(wrongId);
        }));
        assertEquals(List.of("FA-API-007", "FA-API-007", "FA-API-007"), codes(registry));
        assertTrue(registry.resourceTypes().ids().stream().noneMatch(id -> id.namespace().equals("odd")));
    }

    /** The contract's deprecation path: a deprecated element reports FA-API-008 once per owner, and the call still works. */
    @Test
    void fa008ADeprecatedElementIsReportedOncePerOwner() {
        ExtensionRegistry registry = run(addon("oldmod", r -> {
            ExtensionRegistry.reportDeprecatedUse(r, "registerOldThing", "registerThing");
            ExtensionRegistry.reportDeprecatedUse(r, "registerOtherOldThing", "registerThing");
            r.registerResourceType(type("oldmod:mana"));
        }), addon("othermod", r -> ExtensionRegistry.reportDeprecatedUse(r, "registerOldThing", "registerThing")));
        assertEquals(List.of("FA-API-008", "FA-API-008"), codes(registry), registry.problems()::toString);
        ValidationDiagnostic d = registry.diagnostics().get(0);
        assertEquals(DiagnosticSeverity.WARNING, d.severity());
        assertTrue(d.message().contains("registerOldThing"), d.message());
        assertTrue(registry.resourceTypes().find(Identifier.parse("oldmod:mana")).isPresent(), "a warning, not a rejection");
    }

    @Test
    void governanceFindingsAreErrorsAtTheExtensionsLocation() {
        ExtensionRegistry registry = run(addon("thief", r -> r.registerCondition(condition("minecraft:raining"))));
        ValidationDiagnostic d = registry.diagnostics().get(0);
        assertEquals(DiagnosticSeverity.ERROR, d.severity());
        assertEquals(ExtensionRegistry.LOCATION, d.location());
    }
}
