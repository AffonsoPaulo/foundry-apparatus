package dev.affonso.foundryapparatus.api.v1;

import java.util.Optional;

/**
 * The outcome of one registration call: accepted, or rejected with the {@code FA-API-*} code that explains why (the full
 * message is in the startup report).
 *
 * @param accepted whether the registration was kept
 * @param code the diagnostic code of a rejection; empty when accepted
 */
public record RegistrationResult(boolean accepted, Optional<String> code) {

    /** An accepted registration. */
    public static final RegistrationResult ACCEPTED = new RegistrationResult(true, Optional.empty());

    /**
     * A rejected registration.
     *
     * @param code the diagnostic code, such as {@code FA-API-002}
     * @return the result
     */
    public static RegistrationResult rejected(String code) {
        return new RegistrationResult(false, Optional.of(code));
    }
}
