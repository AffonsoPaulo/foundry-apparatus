package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Optional;

/**
 * The contents of one machine storage of an addon resource type: an amount of at most one substance (a chemical, a kind of
 * mana) up to a capacity. Amounts are never negative; implementations use checked {@code long} arithmetic. Foundry wraps
 * every call: if one throws, only that step is skipped ({@code FA-API-009}). Foundry enforces the storage's direction for
 * pipes and players itself: {@link #extract} must always work, because loading saved contents and undoing a failed recipe
 * empty the storage first.
 */
public interface ExtensionStorage {

    /** @return the amount stored, in the type's authoring unit */
    long amount();

    /** @return the most this storage holds */
    long capacity();

    /** @return the substance stored, or empty when the storage is empty or the type has a single kind */
    Optional<Identifier> substance();

    /**
     * Adds up to {@code amount} of {@code substance}.
     *
     * @param substance what to add; empty for types with a single kind
     * @param amount how much, not negative
     * @param simulate {@code true} to only compute the result
     * @return how much was (or would be) added
     */
    long insert(Optional<Identifier> substance, long amount, boolean simulate);

    /**
     * Removes up to {@code amount}.
     *
     * @param amount how much, not negative
     * @param simulate {@code true} to only compute the result
     * @return how much was (or would be) removed
     */
    long extract(long amount, boolean simulate);
}
