package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec 004 §3: the rules for binding presentation and connectors to resource types. */
class ExtensionBindingsTest {

    private static final Identifier MANA = Identifier.of("manamod", "mana");

    private static ExtensionRegistry registry() {
        return ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                ExtensionRegistryGovernanceTest.addon("manamod", r -> r.registerResourceType(ExtensionRegistryGovernanceTest.type("manamod:mana"))),
                ExtensionRegistryGovernanceTest.addon("brokenmod", r -> {
                    throw new IllegalStateException("boom");
                })));
    }

    private static List<String> messages(ExtensionBindings<?> b) {
        return b.diagnostics().stream().map(d -> d.code() + " " + d.message()).toList();
    }

    @Test
    void theOwnerBindsItsTypeOnce() {
        ExtensionBindings<String> b = new ExtensionBindings<>("presentation", registry());
        assertTrue(b.bind("manamod", MANA, "blue").accepted());
        assertEquals(Optional.of("blue"), b.get(MANA));
        RegistrationResult again = b.bind("manamod", MANA, "red");
        assertEquals(Optional.of("FA-API-003"), again.code());
        assertEquals(Optional.of("blue"), b.get(MANA));
    }

    @Test
    void othersUnknownTypesAndFailedModsAreRejected() {
        ExtensionBindings<String> b = new ExtensionBindings<>("presentation", registry());
        assertEquals(Optional.of("FA-API-010"), b.bind("othermod", MANA, "x").code());
        assertEquals(Optional.of("FA-API-010"), b.bind("manamod", Identifier.of("manamod", "nothing"), "x").code());
        assertEquals(Optional.of("FA-API-010"), b.bind("brokenmod", Identifier.of("brokenmod", "mana"), "x").code());
        assertEquals(Optional.of("FA-API-010"), b.bind("manamod", Identifier.of("foundry_apparatus", "energy"), "x").code());
        assertEquals(Optional.empty(), b.get(MANA));
        List<String> m = messages(b);
        assertTrue(m.get(0).contains("'manamod:mana' from 'othermod'") && m.get(0).contains("belongs to 'manamod'"), m.get(0));
        assertTrue(m.get(1).contains("no mod registered that resource type"), m.get(1));
        assertTrue(m.get(2).contains("its extension failed to register"), m.get(2));
    }

    @Test
    void nothingBindsAfterTheWindowCloses() {
        ExtensionBindings<String> b = new ExtensionBindings<>("connector", registry());
        b.close();
        assertEquals(Optional.of("FA-API-004"), b.bind("manamod", MANA, "x").code());
        assertEquals(Optional.of("FA-API-004"), b.rejectLate(MANA).code());
        assertEquals(1, b.diagnostics().size()); // the same finding is kept once
        assertEquals(Optional.empty(), b.get(MANA));
    }

    @Test
    void aRemovedBindingIsGone() {
        ExtensionBindings<String> b = new ExtensionBindings<>("presentation", registry());
        b.bind("manamod", MANA, "blue");
        b.remove(MANA);
        assertEquals(Optional.empty(), b.get(MANA));
        assertTrue(b.bind("manamod", MANA, "red").accepted());
        assertTrue(b.diagnostics().stream().map(ValidationDiagnostic::code).noneMatch("FA-API-003"::equals));
    }
}
