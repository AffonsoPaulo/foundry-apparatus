package dev.affonso.foundryapparatus.core.runtime.scaling;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition.UpgradeConfig;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition.UpgradeConfig.EffectLimits;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.UpgradeModifierSpec;
import java.util.Collection;
import java.util.Map;

/** Adds up the installed upgrade items into one {@link ScalingProfile}, clamped by the machine's limits. */
public final class ScalingProfileCalculator {

    /** Most batches one recipe may run at once. */
    public static final int MAX_PARALLELISM = 256;

    private ScalingProfileCalculator() {
    }

    /**
     * Each spec counts as many times as the items installed (a stack of 3 counts 3):
     * <ul>
     *   <li>speed = {@code 1 + Σ speed}, between 0.1 and {@code limits.max_speed};</li>
     *   <li>energy = {@code 1 - Σ efficiency}, between {@code limits.min_efficiency} and 10;</li>
     *   <li>bonus chance = {@code Σ bonus_chance}, between 0 and {@code limits.max_bonus_chance};</li>
     *   <li>parallelism = {@code max_parallelism + Σ parallelism}, between 1 and 256;</li>
     *   <li>capacity = {@code 1 + Σ capacity}, between 1 and {@code limits.max_capacity};</li>
     *   <li>volume = {@code 1 - Σ silence}, between 0 and 1;</li>
     *   <li>variable bonus = {@code Σ variables[name]} per variable name.</li>
     * </ul>
     * Returns {@link ScalingProfile#IDENTITY} itself when nothing changes.
     */
    public static ScalingProfile compute(UpgradeConfig config, Collection<Map.Entry<UpgradeModifierSpec, Long>> installed) {
        EffectLimits limits = config.limits();
        double speed = 1.0;
        double efficiency = 0.0;
        double bonus = 0.0;
        double capacity = 1.0;
        long parallel = config.maxParallelism();
        double silence = 0.0;
        java.util.Map<String, Double> variables = new java.util.TreeMap<>();
        for (Map.Entry<UpgradeModifierSpec, Long> entry : installed) {
            UpgradeModifierSpec spec = entry.getKey();
            long count = Math.max(0, entry.getValue());
            speed += spec.speed().orElse(0) * count;
            efficiency += spec.efficiency().orElse(0) * count;
            bonus += spec.bonusChance().orElse(0) * count;
            capacity += spec.capacity().orElse(0) * count;
            parallel = Math.min(MAX_PARALLELISM, parallel + (long) spec.parallelism().orElse(0) * count);
            silence += spec.silence().orElse(0) * count;
            for (Map.Entry<String, Double> v : spec.variables().entrySet()) {
                variables.merge(v.getKey(), v.getValue() * count, Double::sum);
            }
        }
        ScalingProfile profile = new ScalingProfile(
                Math.min(limits.maxSpeed(), Math.max(0.1, speed)),
                Math.min(10.0, Math.max(limits.minEfficiency(), 1.0 - efficiency)),
                Math.min(limits.maxBonusChance(), Math.max(0.0, bonus)),
                (int) Math.max(1, Math.min(MAX_PARALLELISM, parallel)),
                Math.min(Math.max(1.0, limits.maxCapacity()), Math.max(1.0, capacity)),
                Math.max(0.0, Math.min(1.0, 1.0 - silence)), variables);
        return profile.equals(ScalingProfile.IDENTITY) ? ScalingProfile.IDENTITY : profile;
    }
}
