package dev.affonso.foundryapparatus.core.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.ActivationPhase;
import dev.affonso.foundryapparatus.core.integration.IntegrationModuleDescriptor.IntegrationModuleStatus;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec 004 T004: the three outcomes of an optional integration module and what the report says for each. */
class IntegrationModuleDescriptorTest {

    private static List<String> codes(IntegrationModuleDescriptor d) {
        return d.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    @Test
    void anAbsentTargetIsAQuietInfo() {
        IntegrationModuleDescriptor d = IntegrationModuleDescriptor.absent("jade", "jade", ActivationPhase.HOST_CALLBACK);
        assertEquals(IntegrationModuleStatus.SKIPPED_ABSENT, d.status());
        assertEquals(List.of("FA-COMPAT-010"), codes(d));
        assertEquals(DiagnosticSeverity.INFO, d.diagnostics().get(0).severity());
        assertTrue(d.diagnostics().get(0).message().contains("'jade'"));
        assertEquals(Optional.empty(), d.detectedTargetVersion());
        assertEquals(Optional.of("FA-COMPAT-010"), d.failureDiagnostic().map(ValidationDiagnostic::code));
    }

    @Test
    void anActiveModuleListsWhatItRegisteredInIdOrder() {
        IntegrationModuleDescriptor d = IntegrationModuleDescriptor.active("mekanism", "mekanism", "10.7.8", "[10.7,10.8)", true,
                List.of(Identifier.parse("foundry_apparatus:chemical")),
                List.of(Identifier.parse("foundry_apparatus:radiation_below"), Identifier.parse("foundry_apparatus:chemical_at_least")),
                ActivationPhase.EXTENSION_WINDOW);
        assertEquals(IntegrationModuleStatus.ACTIVE, d.status());
        assertEquals(List.of(), codes(d));
        assertEquals(Optional.empty(), d.failureDiagnostic());
        assertEquals(List.of(Identifier.parse("foundry_apparatus:chemical_at_least"), Identifier.parse("foundry_apparatus:radiation_below")),
                d.registeredExtensions());
    }

    @Test
    void aVersionOutsideTheTestedRangeWarnsButStillRuns() {
        IntegrationModuleDescriptor d = IntegrationModuleDescriptor.active("ars_nouveau", "ars_nouveau", "6.0.0", "[5.0,6.0)", false,
                List.of(), List.of(), ActivationPhase.EXTENSION_WINDOW);
        assertEquals(IntegrationModuleStatus.ACTIVE, d.status());
        assertEquals(List.of("FA-COMPAT-012"), codes(d));
        String message = d.diagnostics().get(0).message();
        assertTrue(message.contains("ars_nouveau") && message.contains("6.0.0") && message.contains("[5.0,6.0)"), message);
        assertEquals(Optional.empty(), d.failureDiagnostic(), "a range warning alone is not a failure");
    }

    @Test
    void aFailedModuleNamesTheCauseAndRegistersNothing() {
        IntegrationModuleDescriptor d = IntegrationModuleDescriptor.failed("emi", "emi", "2.0.0", "[1.1,1.2)", false,
                new NoSuchMethodError("dev.emi.emi.api.EmiRegistry.addRecipe"), ActivationPhase.HOST_CALLBACK);
        assertEquals(IntegrationModuleStatus.FAILED_INCOMPATIBLE, d.status());
        assertEquals(List.of("FA-COMPAT-012", "FA-COMPAT-011"), codes(d));
        assertTrue(d.failureDiagnostic().orElseThrow().message().contains("NoSuchMethodError: dev.emi.emi.api.EmiRegistry.addRecipe"));
        assertEquals(List.of(), d.registeredResourceTypes());
    }

    @Test
    void modulesSortByModuleId() {
        List<IntegrationModuleDescriptor> sorted = java.util.stream.Stream.of(
                IntegrationModuleDescriptor.absent("mekanism", "mekanism", ActivationPhase.EXTENSION_WINDOW),
                IntegrationModuleDescriptor.absent("emi", "emi", ActivationPhase.HOST_CALLBACK),
                IntegrationModuleDescriptor.absent("ars_nouveau", "ars_nouveau", ActivationPhase.EXTENSION_WINDOW))
                .sorted(IntegrationModuleDescriptor.BY_MODULE).toList();
        assertEquals(List.of("ars_nouveau", "emi", "mekanism"), sorted.stream().map(IntegrationModuleDescriptor::moduleId).toList());
    }
}
