package dev.affonso.foundryapparatus.compat.arsnouveau;

import com.hollingsworth.arsnouveau.api.source.ISourceCap;
import com.hollingsworth.arsnouveau.api.util.SourceUtil;
import com.hollingsworth.arsnouveau.setup.registry.CapabilityRegistry;
import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge;
import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.mod.machine.MachineFeeders;
import dev.affonso.foundryapparatus.platform.neoforge.api.v1.NeoForgeConnectorBindings;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Spec 004 T011: Ars Nouveau Source in and out of machines.
 *
 * <ul>
 *   <li>Ars's Source capability on every face that reaches a Source storage, so relays, wands and Ars machines move Source
 *       in and out, with the face's side mode, direction and per-tick limit. Ars counts in {@code int}: amounts are clamped
 *       at that boundary, never wrapped.</li>
 *   <li>Every {@code integrations.ars_nouveau.source_transfer_interval_ticks}, a machine with room in an input Source
 *       storage takes Source from Ars jars within {@code integrations.ars_nouveau.source_provider_radius}, as Ars machines
 *       do. Machines are staggered by position so they don't all search on the same tick.</li>
 * </ul>
 */
public final class ArsSourceBridge implements FoundryMcExtension {

    /** The most one transfer asks a jar for. */
    static final int MAX_PER_TRANSFER = 1000;

    @Override
    public void register(McExtensionRegistrar registrar) {
        registrar.bindConnector(ArsSourceType.ID, NeoForgeConnectorBindings.forCapability(CapabilityRegistry.SOURCE_CAPABILITY, Handler::new));
        MachineFeeders.register(ArsSourceBridge::pullFromJars);
    }

    static int setting(String key, int fallback) {
        try {
            return dev.affonso.foundryapparatus.platform.neoforge.config.FoundryConfig.settings().integrationLimit(key);
        } catch (RuntimeException e) {
            return fallback; // config not loaded yet
        }
    }

    static void pullFromJars(ServerLevel level, BlockPos pos, ApparatusInstance machine) {
        int interval = Math.max(1, setting("integrations.ars_nouveau.source_transfer_interval_ticks", 10));
        if (Math.floorMod(level.getGameTime() + pos.asLong(), interval) != 0) {
            return;
        }
        int radius = setting("integrations.ars_nouveau.source_provider_radius", 6);
        for (StorageSlotSpec spec : machine.definition().storages()) {
            if (!spec.resourceType().equals(ArsSourceType.ID) || spec.direction() == StorageSlotSpec.Direction.OUT || !spec.automation().exposed()) {
                continue;
            }
            ResourceStorage storage = machine.storage(spec.id()).orElse(null);
            if (!(storage instanceof ExtensionResourceStorage source)) {
                continue;
            }
            long want = Math.min(MAX_PER_TRANSFER, source.insert(Optional.of(ArsSourceType.ID), MAX_PER_TRANSFER, true));
            if (want <= 0) {
                continue;
            }
            long taken = 0;
            for (var provider : SourceUtil.canTakeSource(pos, level, radius)) {
                if (taken >= want || !provider.isValid()) {
                    continue;
                }
                var jar = provider.getSource();
                int before = jar.getSource();
                jar.removeSource((int) Math.min(want - taken, before));
                taken += Math.max(0, before - jar.getSource()); // what the jar really gave
            }
            if (taken > 0) {
                long added = source.insert(Optional.of(ArsSourceType.ID), taken, false);
                if (added < taken) { // never happens: the room was checked this tick, on this thread
                    org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").warn("Ars Source: {} source over the storage's room", taken - added);
                }
                machine.wake();
            }
        }
    }

    /** The Source storages one face reaches, as one Ars Source container. */
    static final class Handler implements ISourceCap {

        private final List<ExternalConnectorBridge.Connection> tanks;

        Handler(List<ExternalConnectorBridge.Connection> tanks) {
            this.tanks = tanks;
        }

        private static int clamp(long value) {
            return (int) Math.max(0, Math.min(Integer.MAX_VALUE, value));
        }

        @Override
        public boolean canAcceptSource(int amount) {
            return receiveSource(amount, true) > 0;
        }

        @Override
        public boolean canProvideSource(int amount) {
            return extractSource(amount, true) >= amount;
        }

        @Override
        public int getMaxExtract() {
            return Integer.MAX_VALUE;
        }

        @Override
        public int getMaxReceive() {
            return Integer.MAX_VALUE;
        }

        @Override
        public int getSource() {
            long sum = 0;
            for (ExternalConnectorBridge.Connection c : tanks) {
                sum = Math.addExact(sum, c.storage().amount());
            }
            return clamp(sum);
        }

        @Override
        public int getSourceCapacity() {
            long sum = 0;
            for (ExternalConnectorBridge.Connection c : tanks) {
                sum = Math.addExact(sum, c.storage().capacity());
            }
            return clamp(sum);
        }

        /** Source changes only through receive and extract, so the face's rules always apply. */
        @Override
        public void setSource(int source) {
        }

        @Override
        public void setMaxSource(int max) {
        }

        @Override
        public int receiveSource(int amount, boolean simulate) {
            long left = Math.max(0, amount);
            for (ExternalConnectorBridge.Connection c : tanks) {
                if (left <= 0) {
                    break;
                }
                ExtensionStorage s = c.storage();
                left -= s.insert(Optional.of(ArsSourceType.ID), left, simulate);
            }
            return clamp(Math.max(0, amount) - left);
        }

        @Override
        public int extractSource(int amount, boolean simulate) {
            long left = Math.max(0, amount);
            for (ExternalConnectorBridge.Connection c : tanks) {
                if (left <= 0) {
                    break;
                }
                left -= c.storage().extract(left, simulate);
            }
            return clamp(Math.max(0, amount) - left);
        }
    }
}
