package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Integrations that fill a machine's storages from the world around it (spec 004 T011: Ars Nouveau Source jars). Each
 * placed machine calls them once per server tick; a feeder keeps itself cheap (its own cadence, an early exit when the
 * machine has nothing for it). A feeder that throws is switched off, so it never stops machines from ticking.
 */
public final class MachineFeeders {

    /**
     * Fills one machine; runs on the server thread. {@code unsided} gives the machine's storages as an unsided neighbour
     * sees them (storage direction, {@code automation.exposed} and per-tick limits applied); compute it only when needed.
     */
    public interface Feeder {
        void feed(ServerLevel level, BlockPos pos, ApparatusInstance machine,
                java.util.function.Supplier<dev.affonso.foundryapparatus.mod.block.FaceAccess> unsided);
    }

    private static final List<Feeder> FEEDERS = new CopyOnWriteArrayList<>();

    private MachineFeeders() {
    }

    public static void register(Feeder feeder) {
        FEEDERS.add(feeder);
    }

    public static void feed(ServerLevel level, BlockPos pos, ApparatusInstance machine,
            java.util.function.Supplier<dev.affonso.foundryapparatus.mod.block.FaceAccess> unsided) {
        if (FEEDERS.isEmpty() || machine.isReadOnlyProtected()) {
            return;
        }
        for (Feeder feeder : FEEDERS) {
            try {
                feeder.feed(level, pos, machine, unsided);
            } catch (RuntimeException | LinkageError e) {
                FEEDERS.remove(feeder);
                org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").error("Foundry Apparatus: integration feeder switched off", e);
            }
        }
    }
}
