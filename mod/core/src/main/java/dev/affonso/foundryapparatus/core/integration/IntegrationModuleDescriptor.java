package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What happened to one optional integration module (spec 004 data-model §1): which mod it targets, the version found, whether
 * it runs, why not, and what it registered. Read by {@code /foundry integrations} and the startup report.
 *
 * @param moduleId the module ({@code mekanism}, {@code ars_nouveau}, {@code jei}, {@code emi}, {@code jade}, {@code kubejs},
 *        {@code crafttweaker})
 * @param targetModId the mod it integrates with
 * @param detectedTargetVersion that mod's version, when installed
 * @param status the outcome
 * @param diagnostics what the report shows for it: {@code FA-COMPAT-010} when skipped, {@code FA-COMPAT-011} when it failed,
 *        {@code FA-COMPAT-012} when the version is outside the tested range (the module is still attempted)
 * @param registeredResourceTypes resource types it registered, in id order
 * @param registeredExtensions conditions, triggers, actions and widgets it registered, in id order
 * @param phase when it activates
 */
public record IntegrationModuleDescriptor(String moduleId, String targetModId, Optional<String> detectedTargetVersion,
        IntegrationModuleStatus status, List<ValidationDiagnostic> diagnostics, List<Identifier> registeredResourceTypes,
        List<Identifier> registeredExtensions, ActivationPhase phase) {

    /** The outcome of activating a module. */
    public enum IntegrationModuleStatus {
        /** Target installed and the module started. */
        ACTIVE,
        /** Target not installed: nothing to do ({@code FA-COMPAT-010}, INFO, no chat noise). */
        SKIPPED_ABSENT,
        /** Target installed but the module failed to start; only this module is off ({@code FA-COMPAT-011}). */
        FAILED_INCOMPATIBLE
    }

    /** When a module activates. */
    public enum ActivationPhase {
        /** Inside the extension registration window, before pass 1 (modules that add resource types or hooks). */
        EXTENSION_WINDOW,
        /** When the host mod calls Foundry (recipe viewers, the inspection HUD). */
        HOST_CALLBACK
    }

    /** Order of {@code /foundry integrations}: by module id. */
    public static final Comparator<IntegrationModuleDescriptor> BY_MODULE = Comparator.comparing(IntegrationModuleDescriptor::moduleId);

    public IntegrationModuleDescriptor {
        Objects.requireNonNull(moduleId, "moduleId");
        Objects.requireNonNull(targetModId, "targetModId");
        Objects.requireNonNull(detectedTargetVersion, "detectedTargetVersion");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(phase, "phase");
        diagnostics = List.copyOf(diagnostics);
        registeredResourceTypes = registeredResourceTypes.stream().sorted().toList();
        registeredExtensions = registeredExtensions.stream().sorted().toList();
    }

    /** Why the module is not active ({@code FA-COMPAT-010} absent, {@code FA-COMPAT-011} failed), if it isn't; shown by {@code /foundry integrations}. */
    public Optional<ValidationDiagnostic> reason() {
        return diagnostics.stream().filter(d -> d.code().equals(DiagnosticCodes.FA_COMPAT_010)
                || d.code().equals(DiagnosticCodes.FA_COMPAT_011)).findFirst();
    }

    /** The target mod is not installed. */
    public static IntegrationModuleDescriptor absent(String moduleId, String targetModId, ActivationPhase phase) {
        return new IntegrationModuleDescriptor(moduleId, targetModId, Optional.empty(), IntegrationModuleStatus.SKIPPED_ABSENT,
                List.of(diagnostic(DiagnosticCodes.FA_COMPAT_010, Map.of("module", moduleId))), List.of(), List.of(), phase);
    }

    /**
     * The target is installed and the module started.
     *
     * @param testedRange the target versions this module was checked against, shown in {@code FA-COMPAT-012}
     * @param inTestedRange whether {@code version} falls in it
     */
    public static IntegrationModuleDescriptor active(String moduleId, String targetModId, String version, String testedRange,
            boolean inTestedRange, List<Identifier> resourceTypes, List<Identifier> extensions, ActivationPhase phase) {
        return new IntegrationModuleDescriptor(moduleId, targetModId, Optional.of(version), IntegrationModuleStatus.ACTIVE,
                rangeWarning(targetModId, version, testedRange, inTestedRange), resourceTypes, extensions, phase);
    }

    /**
     * The target is installed but the module failed to start (for example a class or method missing in that version). What it
     * registered before failing is not listed: the caller discards it.
     */
    public static IntegrationModuleDescriptor failed(String moduleId, String targetModId, String version, String testedRange,
            boolean inTestedRange, Throwable cause, ActivationPhase phase) {
        String detail = cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
        List<ValidationDiagnostic> diagnostics = new java.util.ArrayList<>(rangeWarning(targetModId, version, testedRange, inTestedRange));
        diagnostics.add(diagnostic(DiagnosticCodes.FA_COMPAT_011, Map.of("module", moduleId, "detail", detail)));
        return new IntegrationModuleDescriptor(moduleId, targetModId, Optional.of(version), IntegrationModuleStatus.FAILED_INCOMPATIBLE,
                diagnostics, List.of(), List.of(), phase);
    }

    private static List<ValidationDiagnostic> rangeWarning(String targetModId, String version, String testedRange, boolean inTestedRange) {
        return inTestedRange ? List.of()
                : List.of(diagnostic(DiagnosticCodes.FA_COMPAT_012, Map.of("mod", targetModId, "version", version, "range", testedRange)));
    }

    private static ValidationDiagnostic diagnostic(String code, Map<String, ?> args) {
        return DiagnosticCatalog.bundled().create(code, ExtensionRegistry.LOCATION, args);
    }
}
