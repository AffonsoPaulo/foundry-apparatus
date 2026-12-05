package dev.affonso.foundryapparatus.core.runtime.scaling;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition.UpgradeConfig;
import java.util.Optional;

/**
 * A machine's overclock (spec 003 US4, contract §2.5): each tier multiplies the speed by {@code speedPerTier} and the
 * energy per tick by {@code costPerTier}. Presets: {@code standard} (2, 4: twice as fast for twice the total energy) and
 * {@code perfect} (2, 2: twice as fast for the same total energy).
 */
public record OverclockConfig(double speedPerTier, double costPerTier, int maxTiers) {

    public static final OverclockConfig STANDARD = new OverclockConfig(2, 4, 0);
    public static final OverclockConfig PERFECT = new OverclockConfig(2, 2, 0);

    /** The machine's overclock, or empty when it has none (no {@code overclock}, or {@code max_tiers: 0}). */
    public static Optional<OverclockConfig> of(UpgradeConfig upgrades) {
        int tiers = upgrades.maxTiers().orElse(0);
        if (tiers <= 0) {
            return Optional.empty();
        }
        OverclockConfig base = upgrades.overclockPreset().map(p -> p.equals("perfect") ? PERFECT : STANDARD)
                .orElse(new OverclockConfig(upgrades.speedPerTier().orElse(STANDARD.speedPerTier),
                        upgrades.costPerTier().orElse(STANDARD.costPerTier), 0));
        return Optional.of(new OverclockConfig(base.speedPerTier, base.costPerTier, tiers));
    }

    /** The profile at {@code tier}: speed times {@code speedPerTier^tier}, energy times {@code costPerTier^tier}. */
    public ScalingProfile at(ScalingProfile profile, int tier) {
        if (tier <= 0) {
            return profile;
        }
        return new ScalingProfile(profile.speed() * Math.pow(speedPerTier, tier), profile.energy() * Math.pow(costPerTier, tier),
                profile.bonusChance(), profile.maxParallelism(), profile.capacity());
    }
}
