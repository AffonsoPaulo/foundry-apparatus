package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExtensionRegistryTest {

    @Test
    void builtInMatchesTheBaseTypesAndVocabulary() {
        ExtensionRegistry registry = ExtensionRegistry.builtIn();
        assertEquals(ResourceTypeRegistry.baseTypes().ids(), registry.resourceTypes().ids());
        assertEquals(BuiltinVocabulary.registry().triggerIds(), registry.vocabulary().triggerIds());
        assertTrue(registry.problems().isEmpty());
        assertEquals(BuiltInFoundryExtension.ID, registry.owner(Identifier.parse("foundry_apparatus:energy")).orElseThrow());
    }

    @Test
    void aDuplicateIsRefusedAndTheFirstRegistrationWinsWhateverTheListOrder() {
        FoundryExtension thief = new FoundryExtension() {
            @Override
            public Identifier id() {
                return Identifier.parse("zz_addon:thief");
            }

            @Override
            public void register(ExtensionStagingArea area) {
                area.resourceType(ResourceTypeDescriptor.baseTypes().get(0));
            }
        };
        for (List<FoundryExtension> order : List.of(List.of(thief, new BuiltInFoundryExtension()), List.of(new BuiltInFoundryExtension(), thief))) {
            ExtensionRegistry registry = ExtensionRegistry.freeze(order);
            assertEquals(1, registry.problems().size(), registry.problems()::toString);
            assertEquals(BuiltInFoundryExtension.ID, registry.owner(ResourceTypeDescriptor.baseTypes().get(0).id()).orElseThrow());
        }
    }

    @Test
    void aFailingExtensionIsReportedWithoutStoppingTheOthers() {
        FoundryExtension broken = new FoundryExtension() {
            @Override
            public Identifier id() {
                return Identifier.parse("aa_addon:broken");
            }

            @Override
            public void register(ExtensionStagingArea area) {
                throw new IllegalStateException("boom");
            }
        };
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(broken, new BuiltInFoundryExtension()));
        assertEquals(ResourceTypeRegistry.baseTypes().ids(), registry.resourceTypes().ids());
        assertTrue(registry.problems().get(0).contains("aa_addon:broken"));
    }
}
