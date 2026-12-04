package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** The upgrade items a pack declares, by item id, with their modifiers. Only these go into upgrade slots. */
public record UpgradeCatalog(Map<Identifier, UpgradeModifierSpec> upgrades) {

    public static final UpgradeCatalog EMPTY = new UpgradeCatalog(Map.of());

    public UpgradeCatalog {
        upgrades = Map.copyOf(upgrades);
    }

    /** Every item of kind {@code upgrade}; one without an {@code upgrade} block still fits a slot, with no effect. */
    public static UpgradeCatalog of(Collection<AuxiliaryItemDefinition> items) {
        Map<Identifier, UpgradeModifierSpec> found = new TreeMap<>();
        for (AuxiliaryItemDefinition item : items) {
            if (item.kind() == dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemKind.UPGRADE) {
                found.put(item.header().id(), item.upgrade().orElse(UpgradeModifierSpec.NONE));
            }
        }
        return new UpgradeCatalog(found);
    }

    public Optional<UpgradeModifierSpec> spec(Identifier itemId) {
        return Optional.ofNullable(upgrades.get(itemId));
    }

    public boolean isUpgrade(Identifier itemId) {
        return upgrades.containsKey(itemId);
    }
}
