package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Defensive limits loaded from {@code schemas/v1/limits.json} (single source of truth, ADR 0008). No value
 * is duplicated in Java: {@link #defaults()} reads the copy bundled with {@code :core} at build time.
 */
public record DefensiveLimits(
        long maxFileSizeBytes,
        int maxJsonNestingDepth,
        int maxMultiblockAxisSize,
        int maxMultiblockVolume,
        int maxGraphNodes,
        int maxGraphEdges,
        int maxFuzzySuggestions,
        int maxFuzzyEditDistance,
        long maxCatalogFileBytes,
        int maxCatalogEntries,
        RuntimeDefaults runtimeDefaults) {

    /** Classpath location of the bundled limits file. */
    public static final String RESOURCE = "/foundry_apparatus/schemas/v1/limits.json";

    /** Bootstrap depth used only to read limits.json itself (the file is 2 levels deep). */
    private static final int BOOTSTRAP_DEPTH = 8;

    /**
     * Published runtime defaults. Pre-flight always uses these values; server-config overrides are applied by
     * the runtime only, so validation results never depend on a server configuration.
     */
    public record RuntimeDefaults(
            int maxDelayTicks,
            int maxPendingScheduledActionsPerMachine,
            int maxPendingScheduledActionsGlobal,
            int maxItemStateBytes,
            Logic logic) {
    }

    /** Spec 003 logic, auto-builder and widget limits (contract runtime-diagnostics-and-limits §2). */
    public record Logic(
            int maxActionRadius,
            int minTriggerCooldownTicks,
            int maxLogicStepsPerTickPerMachine,
            int maxGlobalLogicStepsPerTick,
            int maxSpawnedEntitiesInArea,
            int maxLogicRecursionDepth,
            int minAreaCheckIntervalTicks,
            int maxAutoBuildBlocksPerTick,
            int autoBuildCooldownTicks,
            int maxAutoBuildReach,
            int widgetTriggerCooldownTicks,
            int traceBufferCapacity,
            int maxCosmeticEffectsPerMachinePerTick,
            int maxMismatchesPerDiagnostic,
            int oneShotEffectCooldownTicks,
            int maxEffectsPerMachinePerTick) {
    }

    private static volatile DefensiveLimits defaults;

    /** The limits bundled with {@code :core}. */
    public static DefensiveLimits defaults() {
        DefensiveLimits result = defaults;
        if (result == null) {
            try (InputStream in = DefensiveLimits.class.getResourceAsStream(RESOURCE)) {
                if (in == null) {
                    throw new IllegalStateException("Bundled limits not found: " + RESOURCE);
                }
                result = fromLimitsJson(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            defaults = result;
        }
        return result;
    }

    public static DefensiveLimits fromLimitsJson(Path file) throws IOException {
        return fromLimitsJson(Files.readAllBytes(file));
    }

    public static DefensiveLimits fromLimitsJson(InputStream in) throws IOException {
        return fromLimitsJson(in.readAllBytes());
    }

    /** Parses a limits file; throws {@link IllegalArgumentException} when a key is missing or invalid. */
    public static DefensiveLimits fromLimitsJson(byte[] content) {
        JsoncParser.ParseResult parsed = JsoncParser.parse("limits.json", content, BOOTSTRAP_DEPTH);
        JsonObject root = object(parsed.value().orElseThrow(
                () -> new IllegalArgumentException("Malformed limits.json: " + parsed.problems())), "root");
        JsonObject v = object(root.get("validation").orElse(null), "validation");
        JsonObject r = object(root.get("runtime_defaults").orElse(null), "runtime_defaults");
        return new DefensiveLimits(
                number(v, "maxFileSizeBytes"),
                intNumber(v, "maxJsonNestingDepth"),
                intNumber(v, "maxMultiblockAxisSize"),
                intNumber(v, "maxMultiblockVolume"),
                intNumber(v, "maxGraphNodes"),
                intNumber(v, "maxGraphEdges"),
                intNumber(v, "maxFuzzySuggestions"),
                intNumber(v, "maxFuzzyEditDistance"),
                number(v, "maxCatalogFileBytes"),
                intNumber(v, "maxCatalogEntries"),
                new RuntimeDefaults(
                        intNumber(r, "maxDelayTicks"),
                        intNumber(r, "maxPendingScheduledActionsPerMachine"),
                        intNumber(r, "maxPendingScheduledActionsGlobal"),
                        intNumber(r, "maxItemStateBytes"),
                        new Logic(
                                intNumber(r, "maxActionRadius"),
                                nonNegative(r, "minTriggerCooldownTicks"),
                                intNumber(r, "maxLogicStepsPerTickPerMachine"),
                                intNumber(r, "maxGlobalLogicStepsPerTick"),
                                nonNegative(r, "maxSpawnedEntitiesInArea"),
                                intNumber(r, "maxLogicRecursionDepth"),
                                intNumber(r, "minAreaCheckIntervalTicks"),
                                intNumber(r, "maxAutoBuildBlocksPerTick"),
                                nonNegative(r, "autoBuildCooldownTicks"),
                                intNumber(r, "maxAutoBuildReach"),
                                intNumber(r, "widgetTriggerCooldownTicks"),
                                intNumber(r, "traceBufferCapacity"),
                                intNumber(r, "maxCosmeticEffectsPerMachinePerTick"),
                                intNumber(r, "maxMismatchesPerDiagnostic"),
                                nonNegative(r, "oneShotEffectCooldownTicks"),
                                intNumber(r, "maxEffectsPerMachinePerTick"))));
    }

    private static int nonNegative(JsonObject o, String name) {
        if (o.get(name).orElse(null) instanceof JsonNumber n && n.isLong() && n.longValue() >= 0 && n.longValue() <= Integer.MAX_VALUE) {
            return (int) n.longValue();
        }
        throw new IllegalArgumentException("limits.json: '" + name + "' must be a non-negative integer");
    }

    private static JsonObject object(JsonValue value, String name) {
        if (value instanceof JsonObject o) {
            return o;
        }
        throw new IllegalArgumentException("limits.json: '" + name + "' must be an object");
    }

    private static long number(JsonObject o, String name) {
        if (o.get(name).orElse(null) instanceof JsonNumber n && n.isLong() && n.longValue() > 0) {
            return n.longValue();
        }
        throw new IllegalArgumentException("limits.json: '" + name + "' must be a positive integer");
    }

    private static int intNumber(JsonObject o, String name) {
        long value = number(o, name);
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("limits.json: '" + name + "' is too large");
        }
        return (int) value;
    }
}
