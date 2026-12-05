package dev.affonso.foundryapparatus.core.runtime.scaling;

/**
 * What a machine's installed upgrades add up to (spec 003 US4, contract §2.5; supersedes 002's {@code UpgradeModifiers}),
 * already clamped by the machine's {@code upgrades.limits}. Recomputed only when the upgrade slots or the definition change.
 *
 * @param speed recipe speed multiplier: duration is {@code max(1, ceil(base / speed))}
 * @param energy energy multiplier applied to energy inputs ({@code ceil(base * energy)})
 * @param bonusChance percentage points added to each chance output's chance
 * @param maxParallelism most batches of one recipe run at once (1..256)
 * @param capacity multiplier of the energy, fluid and experience storages' capacity (1 up to {@code limits.max_capacity})
 * @param volume volume of the machine's sounds: {@code 1 - Σ silence}, between 0 (silent) and 1
 * @param variableBonus per machine number variable, how much the upgrades raise it above its default
 */
public record ScalingProfile(double speed, double energy, double bonusChance, int maxParallelism, double capacity, double volume,
        java.util.Map<String, Double> variableBonus) {

    /** No upgrade, no extra batch: recipes run exactly as declared. */
    public static final ScalingProfile IDENTITY = new ScalingProfile(1.0, 1.0, 0.0, 1, 1.0);

    public ScalingProfile {
        variableBonus = java.util.Map.copyOf(variableBonus);
    }

    /** Without sound or variable effects. */
    public ScalingProfile(double speed, double energy, double bonusChance, int maxParallelism, double capacity) {
        this(speed, energy, bonusChance, maxParallelism, capacity, 1.0, java.util.Map.of());
    }

    /** Without a capacity effect. */
    public ScalingProfile(double speed, double energy, double bonusChance, int maxParallelism) {
        this(speed, energy, bonusChance, maxParallelism, 1.0);
    }

    /** Speed and energy only (one batch, no bonus chance). */
    public ScalingProfile(double speed, double energy) {
        this(speed, energy, 0.0, 1);
    }

    /** Duration after speed: {@code max(1, ceil(base / speed))}. */
    public int duration(int baseTicks) {
        return (int) Math.max(1, Math.ceil(baseTicks / speed));
    }

    /** Energy after efficiency: {@code ceil(base * energy)}, never negative. */
    public long energy(long base) {
        return (long) Math.max(0, Math.ceil(base * energy));
    }

    /** A chance output's chance with the bonus, at most 100. */
    public double chance(double declared) {
        return Math.min(100.0, declared + bonusChance);
    }
}
