package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.ComponentValuePass;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** FA-REF-005: invalid component values disable only their element, once. */
class ComponentValuePassTest {

    private static final Identifier TEMPER = Identifier.parse("example:temper_steel_sword");

    @Test
    void invalidValueDisablesOnlyItsRecipe() {
        LoadSnapshot pass2 = ComponentValuePass.apply(RuntimeTestSupport.EXAMPLES,
                (spec, patch) -> patch && spec.json().contains("sharpness") ? Optional.of("Unknown enchantment") : Optional.empty());
        List<ValidationDiagnostic> added = pass2.diagnostics().stream()
                .filter(d -> !RuntimeTestSupport.EXAMPLES.diagnostics().contains(d)).toList();
        assertEquals(List.of("FA-REF-005"), added.stream().map(ValidationDiagnostic::code).toList());
        assertEquals("recipes/temper_steel_sword.json", added.get(0).location().relativePath());
        assertTrue(added.get(0).message().contains("Unknown enchantment"), added.get(0).message());
        assertFalse(pass2.reloadable().recipes().containsKey(TEMPER));
        assertTrue(pass2.reloadable().recipes().containsKey(Identifier.parse("example:smelt_iron")));
    }

    @Test
    void validValuesKeepTheSnapshotAndDisabledElementsAreSkipped() {
        assertSame(RuntimeTestSupport.EXAMPLES, ComponentValuePass.apply(RuntimeTestSupport.EXAMPLES, (spec, patch) -> Optional.empty()));
        LoadSnapshot alreadyDisabled = FoundryPackLoader.withFindings(RuntimeTestSupport.EXAMPLES, RuntimeTestSupport.EXAMPLES.pass(),
                List.of(), Set.of("recipe:" + TEMPER));
        LoadSnapshot result = ComponentValuePass.apply(alreadyDisabled, (spec, patch) -> Optional.of("broken"));
        assertSame(alreadyDisabled, result); // the only component specs belong to the disabled recipe
    }
}
