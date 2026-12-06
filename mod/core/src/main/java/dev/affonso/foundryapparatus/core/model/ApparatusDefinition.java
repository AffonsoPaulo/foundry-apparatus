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
        InteractionRules interaction,
        InspectionRules inspection,
        ViewerLayoutRules viewerLayout,
        String startupFieldsDigest) {

    /** Without recipe viewer layout rules: the default layout. */
    public ApparatusDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, BreakRules onBreak, List<VariableDefinition> variables, Optional<Identifier> guiRef,
            Optional<GuiLayoutDefinition> inlineGui, Optional<LogicDefinition> logic, List<Identifier> logicRefs, VisualDefinition visual,
            UpgradeConfig upgrades, ProcessingRules processing, ItemPresentation presentation, InteractionRules interaction,
            InspectionRules inspection, String startupFieldsDigest) {
        this(header, previousIds, displayName, carrier, storages, onBreak, variables, guiRef, inlineGui, logic, logicRefs, visual,
                upgrades, processing, presentation, interaction, inspection, ViewerLayoutRules.DEFAULT, startupFieldsDigest);
    }

    /** Without inspection rules: everything shows (the {@code full} profile). */
    public ApparatusDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, BreakRules onBreak, List<VariableDefinition> variables, Optional<Identifier> guiRef,
            Optional<GuiLayoutDefinition> inlineGui, Optional<LogicDefinition> logic, List<Identifier> logicRefs, VisualDefinition visual,
            UpgradeConfig upgrades, ProcessingRules processing, ItemPresentation presentation, InteractionRules interaction,
            String startupFieldsDigest) {
        this(header, previousIds, displayName, carrier, storages, onBreak, variables, guiRef, inlineGui, logic, logicRefs, visual,
                upgrades, processing, presentation, interaction, InspectionRules.FULL, startupFieldsDigest);
    }

    /** Without interaction rules: the defaults. */
    public ApparatusDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, BreakRules onBreak, List<VariableDefinition> variables, Optional<Identifier> guiRef,
            Optional<GuiLayoutDefinition> inlineGui, Optional<LogicDefinition> logic, List<Identifier> logicRefs, VisualDefinition visual,
            UpgradeConfig upgrades, ProcessingRules processing, ItemPresentation presentation, String startupFieldsDigest) {
        this(header, previousIds, displayName, carrier, storages, onBreak, variables, guiRef, inlineGui, logic, logicRefs, visual,
                upgrades, processing, presentation, InteractionRules.DEFAULT, startupFieldsDigest);
    }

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

    /**
     * Upgrade slots, which upgrades go in and how many of each, parallelism and overclock (parallelism/overclock are
     * phase-gated {@code scaling}).
     *
     * @param accepts the upgrade items (ids or tags) this machine takes; empty means every upgrade of the pack
     * @param maxPerUpgrade how many of one upgrade the machine holds at most, all slots together; empty means no limit
     *     beyond the slots
     * @param upgradeLimits per-upgrade limits, winning over {@code maxPerUpgrade}
     * @param tierNext the machine a tier upgrade item turns this one into ({@code tier.next}), if any
     */
    public record UpgradeConfig(int slots, int maxParallelism, Optional<String> overclockPreset,
            OptionalDouble speedPerTier, OptionalDouble costPerTier, OptionalInt maxTiers,
            List<StorageSlotSpec.ResourceRef> accepts, OptionalInt maxPerUpgrade, java.util.Map<Identifier, Integer> upgradeLimits,
            Optional<Identifier> tierNext, EffectLimits limits) {

        /**
         * Caps of the combined upgrade effects ({@code upgrades.limits}; phase-gated {@code scaling}). Distinct from
         * {@code upgrade_limits}, which caps how many of one upgrade item a machine holds.
         *
         * @param maxSpeed highest combined speed multiplier (at least 1)
         * @param minEfficiency lowest combined energy multiplier, in (0, 1]
         * @param maxBonusChance most percentage points upgrades add to chance outputs, 0..100
         * @param maxCapacity highest combined storage capacity multiplier (at least 1)
         */
        public record EffectLimits(double maxSpeed, double minEfficiency, double maxBonusChance, double maxCapacity) {
            public static final EffectLimits DEFAULT = new EffectLimits(16.0, 0.25, 50.0, 4.0);
        }

        public UpgradeConfig(int slots, int maxParallelism, Optional<String> overclockPreset, OptionalDouble speedPerTier,
                OptionalDouble costPerTier, OptionalInt maxTiers, List<StorageSlotSpec.ResourceRef> accepts, OptionalInt maxPerUpgrade,
                java.util.Map<Identifier, Integer> upgradeLimits, Optional<Identifier> tierNext) {
            this(slots, maxParallelism, overclockPreset, speedPerTier, costPerTier, maxTiers, accepts, maxPerUpgrade, upgradeLimits,
                    tierNext, EffectLimits.DEFAULT);
        }
        public static final UpgradeConfig NONE = new UpgradeConfig(0, 1, Optional.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalInt.empty());

        public UpgradeConfig(int slots, int maxParallelism, Optional<String> overclockPreset,
                OptionalDouble speedPerTier, OptionalDouble costPerTier, OptionalInt maxTiers) {
            this(slots, maxParallelism, overclockPreset, speedPerTier, costPerTier, maxTiers, List.of(), OptionalInt.empty(), java.util.Map.of());
        }

        public UpgradeConfig(int slots, int maxParallelism, Optional<String> overclockPreset, OptionalDouble speedPerTier,
                OptionalDouble costPerTier, OptionalInt maxTiers, List<StorageSlotSpec.ResourceRef> accepts, OptionalInt maxPerUpgrade,
                java.util.Map<Identifier, Integer> upgradeLimits) {
            this(slots, maxParallelism, overclockPreset, speedPerTier, costPerTier, maxTiers, accepts, maxPerUpgrade, upgradeLimits,
                    Optional.empty());
        }

        /** The same rules for a machine with another {@code tier.next}. */
        public UpgradeConfig withTierNext(Optional<Identifier> next) {
            return new UpgradeConfig(slots, maxParallelism, overclockPreset, speedPerTier, costPerTier, maxTiers, accepts, maxPerUpgrade,
                    upgradeLimits, next, limits);
        }

        public UpgradeConfig {
            accepts = List.copyOf(accepts);
            upgradeLimits = java.util.Map.copyOf(upgradeLimits);
        }

        /** How many of {@code upgrade} the machine may hold, all slots together ({@link Long#MAX_VALUE} without a limit). */
        public long limitOf(Identifier upgrade) {
            Integer own = upgradeLimits.get(upgrade);
            if (own != null) {
                return own;
            }
            return maxPerUpgrade.isPresent() ? maxPerUpgrade.getAsInt() : Long.MAX_VALUE;
        }

        /** Whether this machine takes {@code upgrade}, given how to test a reference (tags need the game's tag data). */
        public boolean takes(Identifier upgrade, java.util.function.Predicate<StorageSlotSpec.ResourceRef> matches) {
            return accepts.isEmpty() || accepts.stream().anyMatch(matches);
        }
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
