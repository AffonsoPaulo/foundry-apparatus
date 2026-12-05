package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/** Auxiliary blocks ({@code blocks/}) and items ({@code items/}). */
public final class AuxiliaryDefinitions {

    private AuxiliaryDefinitions() {
    }

    public enum AuxiliaryBlockKind { CASING, HATCH }

    public enum HatchDirection { IN, OUT, BOTH }

    /**
     * Hatch delegating to a machine storage: no buffer and no capacity of its own (ADR 0010).
     *
     * @param storage machine storage id; optional only when the machine has exactly one compatible storage
     * @param maxTransferPerTick absent means unlimited; {@code > 0} when present
     */
    /**
     * @param autoEject the hatch pushes its storage's contents into the blocks next to it (outside the structure)
     * @param autoPull the hatch pulls from the blocks next to it into its storage
     * @param autoInterval ticks to wait after a try that moved nothing
     */
    public record HatchSpec(Identifier resourceType, Optional<String> storage, HatchDirection direction,
            OptionalLong maxTransferPerTick, boolean exclusive, boolean autoEject, boolean autoPull, int autoInterval, SourceSpan span) {

        public static final int DEFAULT_AUTO_INTERVAL = 20;

        public HatchSpec(Identifier resourceType, Optional<String> storage, HatchDirection direction,
                OptionalLong maxTransferPerTick, boolean exclusive, SourceSpan span) {
            this(resourceType, storage, direction, maxTransferPerTick, exclusive, false, false, DEFAULT_AUTO_INTERVAL, span);
        }

        /** Whether the hatch moves anything by itself. */
        public boolean automatic() {
            return autoEject && direction != HatchDirection.IN || autoPull && direction != HatchDirection.OUT;
        }

        /**
         * The machine storage this hatch reaches: the named one if it holds the hatch's resource type, or the machine's
         * only storage of that type.
         */
        public Optional<StorageSlotSpec> boundStorage(ApparatusDefinition machine) {
            if (storage.isPresent()) {
                return machine.storage(storage.get()).filter(s -> s.resourceType().equals(resourceType));
            }
            List<StorageSlotSpec> compatible = machine.storages().stream().filter(s -> s.resourceType().equals(resourceType)).toList();
            return compatible.size() == 1 ? Optional.of(compatible.get(0)) : Optional.empty();
        }
    }

    public record AuxiliaryBlockDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName,
            AuxiliaryBlockKind kind, BlockPhysicalProperties properties, Optional<HatchSpec> hatch, VisualDefinition visual,
            ItemPresentation presentation) {
        public AuxiliaryBlockDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName,
                AuxiliaryBlockKind kind, BlockPhysicalProperties properties, Optional<HatchSpec> hatch, VisualDefinition visual) {
            this(header, previousIds, displayName, kind, properties, hatch, visual, ItemPresentation.DEFAULT);
        }

        public AuxiliaryBlockDefinition {
            previousIds = List.copyOf(previousIds);
        }
    }

    public enum AuxiliaryItemKind { ASSEMBLY_TOOL, UPGRADE, TIER_UPGRADE }

    /**
     * A tier upgrade item (like Mekanism's Tier Installer): used on one of {@code appliesTo}, it turns the machine into
     * {@code target}, or, without a target, into that machine's {@code tier.next}.
     *
     * @param consume whether one item is used up per upgrade (never in creative)
     * @param requireSneak whether the player must sneak to apply it
     * @param ownerOnly whether only the machine's owner (or anyone, for a machine without owner) may apply it
     * @param sound the sound played on success; empty plays the default smithing sound
     */
    public record TierUpgradeSpec(List<Identifier> appliesTo, Optional<Identifier> target, boolean consume, boolean requireSneak,
            boolean ownerOnly, Optional<Identifier> sound, SourceSpan span) {
        public TierUpgradeSpec {
            appliesTo = List.copyOf(appliesTo);
        }
    }

    /**
     * What one upgrade item adds per item installed.
     *
     * @param silence share of the machine's sound volume taken off (0.25: four of them silence it)
     * @param variables how much each named machine number variable is raised above its default
     */
    public record UpgradeModifierSpec(OptionalDouble speed, OptionalDouble efficiency, OptionalDouble bonusChance,
            OptionalDouble capacity, OptionalInt parallelism, OptionalDouble silence, java.util.Map<String, Double> variables) {
        public static final UpgradeModifierSpec NONE = new UpgradeModifierSpec(OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalDouble.empty(), OptionalInt.empty());

        public UpgradeModifierSpec {
            variables = java.util.Map.copyOf(variables);
        }

        public UpgradeModifierSpec(OptionalDouble speed, OptionalDouble efficiency, OptionalDouble bonusChance, OptionalDouble capacity,
                OptionalInt parallelism) {
            this(speed, efficiency, bonusChance, capacity, parallelism, OptionalDouble.empty(), java.util.Map.of());
        }
    }

    public record AuxiliaryItemDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName,
            AuxiliaryItemKind kind, int maxStackSize, int maxDurability, Optional<UpgradeModifierSpec> upgrade,
            VisualDefinition visual, ItemPresentation presentation, Optional<TierUpgradeSpec> tierUpgrade) {
        public AuxiliaryItemDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName,
                AuxiliaryItemKind kind, int maxStackSize, int maxDurability, Optional<UpgradeModifierSpec> upgrade, VisualDefinition visual,
                ItemPresentation presentation) {
            this(header, previousIds, displayName, kind, maxStackSize, maxDurability, upgrade, visual, presentation, Optional.empty());
        }

        public AuxiliaryItemDefinition(DefinitionHeader header, List<Identifier> previousIds, String displayName,
                AuxiliaryItemKind kind, int maxStackSize, int maxDurability, Optional<UpgradeModifierSpec> upgrade, VisualDefinition visual) {
            this(header, previousIds, displayName, kind, maxStackSize, maxDurability, upgrade, visual, ItemPresentation.DEFAULT);
        }

        public AuxiliaryItemDefinition {
            previousIds = List.copyOf(previousIds);
        }
    }
}
