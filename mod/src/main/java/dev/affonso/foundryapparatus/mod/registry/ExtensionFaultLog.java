package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.integration.ExtensionDispatch;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs failures inside addon code that happen outside machine logic (recipe conditions): {@code FA-API-009}, at most once
 * every 10 seconds per extension and step, with a count of the ones held back.
 */
public final class ExtensionFaultLog {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final long INTERVAL_MILLIS = 10_000;
    private static final Map<String, long[]> LAST = new HashMap<>();

    private ExtensionFaultLog() {
    }

    public static synchronized void log(ExtensionDispatch.Fault fault) {
        String key = fault.owner() + "|" + fault.step();
        long now = System.currentTimeMillis();
        long[] last = LAST.computeIfAbsent(key, k -> new long[] {Long.MIN_VALUE / 2, 0});
        if (now - last[0] < INTERVAL_MILLIS) {
            last[1]++;
            return;
        }
        String repeated = last[1] > 0 ? " (" + last[1] + " more since the last report)" : "";
        last[0] = now;
        last[1] = 0;
        LOGGER.warn("[FA-API-009] Extension '{}' failed in {}: {}; only that step was skipped{}", fault.owner(), fault.step(),
                fault.detail(), repeated);
    }
}
