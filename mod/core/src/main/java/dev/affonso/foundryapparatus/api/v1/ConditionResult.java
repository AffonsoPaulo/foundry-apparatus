package dev.affonso.foundryapparatus.api.v1;

/** What a condition found. {@link #UNKNOWN} skips the rule, the safe choice when something can't be checked. */
public enum ConditionResult {
    /** The condition holds. */
    TRUE,
    /** The condition doesn't hold. */
    FALSE,
    /** The condition can't be checked now (for example, an unloaded area). */
    UNKNOWN
}
