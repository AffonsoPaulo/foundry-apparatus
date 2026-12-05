package dev.affonso.foundryapparatus.api.v1;

import java.util.Optional;
import java.util.OptionalDouble;

/** What logic extensions can read about the machine running them. */
public interface MachineView {

    /**
     * A machine variable as a number (booleans read as 0 or 1; text variables are not readable here).
     *
     * @param name the variable name
     * @return its value, or empty when the machine has no such variable or it holds text
     */
    OptionalDouble variable(String name);

    /** @return the operational state in lower case ({@code idle}, {@code running}, {@code paused}, {@code errored}) */
    Optional<String> machineState();

    /** @return whether a multiblock is formed; empty for other machines */
    Optional<Boolean> formed();

    /**
     * A storage's amount in its authoring unit (items, mB, FE, experience points...).
     *
     * @param storageId the storage id
     * @return the amount, or empty when there is no such storage
     */
    OptionalDouble resourceAmount(String storageId);
}
