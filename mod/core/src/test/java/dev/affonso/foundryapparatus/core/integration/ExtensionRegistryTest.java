package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExtensionRegistryTest {

    @Test
    void builtInMatchesTheBaseTypesAndVocabulary() {
        ExtensionRegistry registry = ExtensionRegistry.builtIn();
        assertEquals(ResourceTypeRegistry.baseTypes().ids(), registry.resourceTypes().ids());
        assertEquals(BuiltinVocabulary.registry().triggerIds(), registry.vocabulary().triggerIds());
        assertEquals(BuiltinVocabulary.registry().conditionIds(), registry.vocabulary().conditionIds());
        assertEquals(BuiltinVocabulary.registry().actionIds(), registry.vocabulary().actionIds());
        assertEquals(BuiltinVocabulary.registry().widgetIds(), registry.vocabulary().widgetIds());
        assertTrue(registry.diagnostics().isEmpty(), registry.problems()::toString);
        assertEquals("foundry_apparatus", registry.owner(Identifier.parse("foundry_apparatus:energy")).orElseThrow());
        assertTrue(registry.frozen());
    }

    @Test
    void builtInWordsAreNotOfferedAsAddonLogic() {
        ExtensionRegistry registry = ExtensionRegistry.builtIn();
        Identifier condition = BuiltinVocabulary.registry().conditionIds().first();
        Identifier action = BuiltinVocabulary.registry().actionIds().first();
        assertTrue(registry.customCondition(condition).isEmpty());
        assertTrue(registry.customAction(action).isEmpty());
    }

    @Test
    void theResultDoesNotDependOnTheDiscoveryOrder() {
        var a = ExtensionRegistryGovernanceTest.addon("alpha", r -> r.registerResourceType(ExtensionRegistryGovernanceTest.type("alpha:mana")));
        var b = ExtensionRegistryGovernanceTest.addon("beta", r -> r.registerResourceType(ExtensionRegistryGovernanceTest.type("beta:steam")));
        var c = ExtensionRegistryGovernanceTest.addon("gamma", r -> r.registerResourceType(ExtensionRegistryGovernanceTest.type("other:x")));
        var d = ExtensionRegistryGovernanceTest.addon("delta", r -> {
            throw new IllegalStateException("delta broke");
        });
        ExtensionRegistry one = ExtensionRegistry.freeze(List.of(a, d, BuiltInFoundryExtension.provider(), b, c));
        ExtensionRegistry two = ExtensionRegistry.freeze(List.of(c, b, d, a, BuiltInFoundryExtension.provider()));
        assertEquals(one.resourceTypes().ids(), two.resourceTypes().ids());
        assertEquals(2, one.problems().size(), one.problems()::toString);
        assertEquals(one.problems(), two.problems());
    }
}
