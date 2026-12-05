package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.model.BreakRules;
import dev.affonso.foundryapparatus.core.model.BreakRules.Rule;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits a broken machine's contents by its {@code on_break} rules (FR-026, FR-038). It empties, on the instance it is
 * given (a copy of the live one), every storage whose contents drop or are discarded, so what is left is exactly what
 * the machine's item keeps.
 *
 * <p>Every decision depends only on the storage it is about, so applying the planner twice (once to the live machine,
 * once to a copy for the dropped item, in either order) always splits the contents the same way: nothing is dropped
 * twice or lost. Safety rules: an item storage that would spill more than {@code maxDropStacks} stacks goes into the
 * item instead of the ground (never thousands of entities); with {@code spillKeptItems} (the kept state is too large
 * for an item), kept item storages spill instead. A recipe in progress stays with the item when the rules keep
 * anything (its {@code START} inputs were already consumed; {@code END} inputs that spilled are simply missing when it
 * completes, and completion is all-or-nothing), and is lost with everything else under {@code discard}.
 */
public final class BreakPlanner {

    /** What leaves the machine: item stacks to spill and experience points to drop as orbs. */
    public record Result(List<ItemStackValue> drops, long xp, boolean keepsContents) {
        public Result {
            drops = List.copyOf(drops);
        }
    }

    private BreakPlanner() {
    }

    public static Result apply(ApparatusInstance copy, BreakRules rules, int maxDropStacks, boolean spillKeptItems) {
        List<ItemStackValue> drops = new ArrayList<>();
        long xp = 0;
        for (StorageSlotSpec spec : copy.definition().storages()) {
            ResourceStorage storage = copy.storages().get(spec.id());
            if (storage == null || storage.isEmpty()) {
                continue;
            }
            Rule rule = rules.rule(spec);
            if (storage instanceof ItemResourceStorage items) {
                spill(items, rule, maxDropStacks, spillKeptItems, drops);
            } else if (storage instanceof XpResourceStorage points) {
                if (rule == Rule.DROP) {
                    xp += points.extract(Long.MAX_VALUE, false);
                } else if (rule == Rule.DISCARD) {
                    points.extract(Long.MAX_VALUE, false);
                }
            } else if (rule != Rule.KEEP) {
                if (storage instanceof FluidResourceStorage fluid) {
                    fluid.extract(v -> true, Long.MAX_VALUE, false);
                } else if (storage instanceof EnergyResourceStorage energy) {
                    energy.extract(Long.MAX_VALUE, false);
                } else if (storage instanceof dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage addon) {
                    addon.extract(addon.amount(), false); // addon contents (kept in the item by default) can't drop as items
                }
            }
        }
        drops.addAll(copy.takePreservedUpgrades()); // upgrades that no longer fit always drop
        // upgrade slots follow the machine's rule for items (drop unless on_break keeps items)
        copy.upgrades().filter(u -> !u.isEmpty())
                .ifPresent(u -> spill(u, upgradeRule(rules), maxDropStacks, spillKeptItems, drops));
        return new Result(drops, xp, keepsContents(copy, rules, spillKeptItems));
    }

    /** The rule the upgrade slots follow: the machine's rule for items. */
    public static Rule upgradeRule(BreakRules rules) {
        return rules.byType().getOrDefault("items", BreakRules.DEFAULT.byType().get("items"));
    }

    private static void spill(ItemResourceStorage items, Rule rule, int maxDropStacks, boolean spillKeptItems,
            List<ItemStackValue> drops) {
        if (rule == Rule.KEEP && !spillKeptItems) {
            return;
        }
        if (rule == Rule.DISCARD) {
            items.extract(v -> true, Long.MAX_VALUE, false);
            return;
        }
        long needed = 0;
        for (ItemStackValue stack : items.extract(v -> true, Long.MAX_VALUE, true)) {
            needed += (stack.count() + stack.variant().maxStackSize() - 1) / stack.variant().maxStackSize();
        }
        if (!spillKeptItems && needed > maxDropStacks) {
            return; // too much to spill: it stays in the item
        }
        drops.addAll(items.extract(v -> true, Long.MAX_VALUE, false));
    }

    /** Whether the copy, after {@link #apply}, still holds something worth keeping in the machine item. */
    public static boolean keepsContents(ApparatusInstance copy, BreakRules rules, boolean spillKeptItems) {
        boolean rulesKeep = spillKeptItems || copy.definition().storages().stream().anyMatch(s -> rules.rule(s) == Rule.KEEP);
        return !copy.preservedStorages().isEmpty() || copy.activeRecipe().isPresent() && rulesKeep
                || copy.storages().values().stream().anyMatch(s -> !s.isEmpty() && !(s instanceof dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage))
                || copy.upgrades().filter(u -> !u.isEmpty()).isPresent();
    }
}
