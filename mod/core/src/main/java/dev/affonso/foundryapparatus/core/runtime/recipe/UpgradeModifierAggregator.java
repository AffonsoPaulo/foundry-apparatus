package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec;
import java.util.Collection;

/**
 * Aggregates the modifiers of the upgrade items installed in a machine. Phase 1 applies {@code speed} (recipe duration)
 * and {@code efficiency} (energy inputs); parallelism and overclock are phase-gated ({@code scaling}, spec 003).
 */
public final class UpgradeModifierAggregator {

    /** Aggregated modifiers. */
    public record UpgradeModifiers(double speedMultiplier, double energyMultiplier) {

        public static final UpgradeModifiers NONE = new UpgradeModifiers(1.0, 1.0);

        /** Duration after speed upgrades: {@code max(1, ceil(base / speed))}. */
        public int duration(int baseTicks) {
            return (int) Math.max(1, Math.ceil(baseTicks / speedMultiplier));
        }

        /** Energy amount after efficiency upgrades: {@code ceil(base * multiplier)}, never negative. */
        public long energy(long base) {
            return (long) Math.max(0, Math.ceil(base * energyMultiplier));
        }
    }

    private UpgradeModifierAggregator() {
    }

    /**
     * speed multiplier = {@code 1 + Σ speed} (at least 0.1); energy multiplier = {@code 1 - Σ efficiency} clamped to
     * {@code [0.1, 10]}.
     */
    public static UpgradeModifiers aggregate(Collection<UpgradeModifierSpec> installed) {
        return aggregateCounted(installed.stream().map(s -> java.util.Map.entry(s, 1L)).toList());
    }

    /** Same as {@link #aggregate}, each spec counted as many times as the upgrade items installed (a stack of 3 counts 3). */
    public static UpgradeModifiers aggregateCounted(Collection<java.util.Map.Entry<UpgradeModifierSpec, Long>> installed) {
        double speed = 1.0;
        double efficiency = 0.0;
        for (java.util.Map.Entry<UpgradeModifierSpec, Long> entry : installed) {
            UpgradeModifierSpec spec = entry.getKey();
            long count = Math.max(0, entry.getValue());
            speed += spec.speed().orElse(0) * count;
            efficiency += spec.efficiency().orElse(0) * count;
        }
        return new UpgradeModifiers(Math.max(0.1, speed), Math.min(10.0, Math.max(0.1, 1.0 - efficiency)));
    }
}
