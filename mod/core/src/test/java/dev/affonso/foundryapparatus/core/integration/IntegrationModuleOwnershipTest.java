package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Spec 004 T006: Foundry's optional integration modules register under Foundry's own namespace but are extension code, not
 * built-in: their conditions are dispatched, their resource types get storages, and a broken module never switches off
 * Foundry's built-in types.
 */
class IntegrationModuleOwnershipTest {

    @AfterEach
    void reset() {
        ExtensionDispatch.reset();
    }

    /** What a module looks like to the registry: owner foundry_apparatus, a provider other than the built-in one. */
    private static ExtensionProvider module(String name, Consumer<ExtensionRegistrar> body) {
        FoundryExtension extension = new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return FoundryApiV1.API_VERSION;
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                body.accept(registrar);
            }
        };
        return new ExtensionProvider(extension, Optional.of(BuiltInFoundryExtension.OWNER), "dev.example.Modules$" + name);
    }

    @Test
    void aModulesConditionAndResourceTypeAreExtensionCode() {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                module("ars", r -> {
                    r.registerCondition(ExtensionRegistryGovernanceTest.condition("foundry_apparatus:source_full"));
                    r.registerResourceType(ExtensionRegistryGovernanceTest.type("foundry_apparatus:source"));
                })));
        assertEquals(List.of(), registry.problems());
        assertTrue(registry.customCondition(Identifier.parse("foundry_apparatus:source_full")).isPresent(), "dispatched as extension code");
        ExtensionDispatch.install(registry);
        assertTrue(ExtensionDispatch.resourceType(Identifier.parse("foundry_apparatus:source")).isPresent(), "gets an extension storage");
        assertFalse(ExtensionDispatch.resourceType(Identifier.parse("foundry_apparatus:energy")).isPresent(), "built-in types stay native");
    }

    @Test
    void aBrokenModuleNeverSwitchesOffFoundrysOwnTypes() {
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                module("broken", r -> {
                    r.registerCondition(ExtensionRegistryGovernanceTest.condition("foundry_apparatus:half"));
                    throw new NoClassDefFoundError("mekanism/api/Chemical");
                })));
        assertEquals(List.of("FA-API-006"), registry.diagnostics().stream().map(d -> d.code()).toList());
        assertFalse(registry.failedOwners().contains(BuiltInFoundryExtension.OWNER), "Foundry's namespace stays available");
        assertFalse(registry.resourceTypes().unavailableNamespaces().contains(BuiltInFoundryExtension.OWNER));
        assertTrue(registry.customCondition(Identifier.parse("foundry_apparatus:half")).isEmpty(), "the module left nothing behind");
    }

    @Test
    void foundrysBuiltInRunsBeforeItsModulesAndAddons() {
        List<String> ran = new java.util.ArrayList<>();
        ExtensionRegistry.freeze(List.of(module("aaa", r -> ran.add("module")),
                ExtensionRegistryGovernanceTest.addon("aaa_mod", r -> ran.add("addon")), wrapBuiltIn(ran)));
        assertEquals("built-in", ran.get(0));
    }

    private static ExtensionProvider wrapBuiltIn(List<String> ran) {
        FoundryExtension real = new BuiltInFoundryExtension();
        FoundryExtension spy = new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return real.requiredApiVersion();
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                ran.add("built-in");
                real.register(registrar);
            }
        };
        return new ExtensionProvider(spy, Optional.of(BuiltInFoundryExtension.OWNER), BuiltInFoundryExtension.class.getName());
    }
}
