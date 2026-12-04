package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * A machine ({@code machines/}).
 *
 * <p>Startup scope (requires a restart to change; basis of the startup digest): {@code id}, {@code previousIds},
 * {@code carrier} except the multiblock pattern/key, {@code storages}, {@code onBreak}, {@code displayName}
 * and asset references. Reloadable scope: multiblock pattern/key, GUI, logic, upgrades and non-registry visuals.
 *
 * @param startupFieldsDigest SHA-256 hex digest of the startup-scoped fields
 */
public record ApparatusDefinition(
        DefinitionHeader header,
        List<Identifier> previousIds,
        String displayName,
        CarrierDefinition carrier,
        List<StorageSlotSpec> storages,
        BreakRules onBreak,
        List<VariableDefinition> variables,
        Optional<Identifier> guiRef,
        Optional<GuiLayoutDefinition> inlineGui,
        Optional<LogicDefinition> logic,
        List<Identifier> logicRefs,
        VisualDefinition visual,
        UpgradeConfig upgrades,
        ProcessingRules processing,
        ItemPresentation presentation,
        String startupFieldsDigest) {

    /** Without an item presentation: the defaults. */
    public ApparatusDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, BreakRules onBreak, List<VariableDefinition> variables, Optional<Identifier> guiRef,
            Optional<GuiLayoutDefinition> inlineGui, Optional<LogicDefinition> logic, List<Identifier> logicRefs, VisualDefinition visual,
            UpgradeConfig upgrades, ProcessingRules processing, String startupFieldsDigest) {
        this(header, previousIds, displayName, carrier, storages, onBreak, variables, guiRef, inlineGui, logic, logicRefs, visual,
                upgrades, processing, ItemPresentation.DEFAULT, startupFieldsDigest);
    }

    /** Without processing rules: the defaults. */
    public ApparatusDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, BreakRules onBreak, List<VariableDefinition> variables, Optional<Identifier> guiRef,
            Optional<GuiLayoutDefinition> inlineGui, Optional<LogicDefinition> logic, List<Identifier> logicRefs, VisualDefinition visual,
            UpgradeConfig upgrades, String startupFieldsDigest) {
        this(header, previousIds, displayName, carrier, storages, onBreak, variables, guiRef, inlineGui, logic, logicRefs, visual,
                upgrades, ProcessingRules.DEFAULT, startupFieldsDigest);
    }

    /** Upgrade slots, parallelism and overclock (parallelism/overclock are phase-gated {@code scaling}). */
    public record UpgradeConfig(int slots, int maxParallelism, Optional<String> overclockPreset,
            OptionalDouble speedPerTier, OptionalDouble costPerTier, OptionalInt maxTiers) {
        public static final UpgradeConfig NONE = new UpgradeConfig(0, 1, Optional.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalInt.empty());
    }

    public ApparatusDefinition {
        previousIds = List.copyOf(previousIds);
        storages = List.copyOf(storages);
        variables = List.copyOf(variables);
        logicRefs = List.copyOf(logicRefs);
    }

    public Identifier id() {
        return header.id();
    }

    public Optional<StorageSlotSpec> storage(String storageId) {
        return storages.stream().filter(s -> s.id().equals(storageId)).findFirst();
    }

    public Optional<VariableDefinition> variable(String name) {
        return variables.stream().filter(v -> v.name().equals(name)).findFirst();
    }
}
