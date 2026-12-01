package dev.affonso.foundryapparatus.core.api;

import java.util.Locale;
import java.util.Optional;

/** Mod loader platform. */
public enum Platform {
    NEOFORGE,
    FABRIC;

    /** The lowercase name used in JSON ({@code neoforge}, {@code fabric}). */
    public String jsonName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<Platform> fromJsonName(String name) {
        for (Platform p : values()) {
            if (p.jsonName().equals(name)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }
}
