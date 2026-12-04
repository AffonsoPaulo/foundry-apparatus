package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import java.util.List;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * The energy storages one face exposes, as one NeoForge energy storage. Storages hold FE as {@code long}; every value
 * crossing this interface is clamped to {@code int} per call (ADR 0010).
 */
final class ApparatusEnergyStorage implements IEnergyStorage {

    private final List<FaceAccess.Entry> storages;

    ApparatusEnergyStorage(List<FaceAccess.Entry> storages) {
        this.storages = storages;
    }

    private static int clamp(long value) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0, value));
    }

    @Override
    public int receiveEnergy(int maxReceive, boolean simulate) {
        long remaining = maxReceive;
        for (FaceAccess.Entry entry : storages) {
            if (remaining <= 0) {
                break;
            }
            if (entry.insert()) {
                long moved = ((EnergyResourceStorage) entry.storage()).insert(entry.limit().allowIn(remaining), simulate);
                if (!simulate) {
                    entry.limit().spentIn(moved);
                }
                remaining -= moved;
            }
        }
        return clamp(maxReceive - remaining);
    }

    @Override
    public int extractEnergy(int maxExtract, boolean simulate) {
        long remaining = maxExtract;
        for (FaceAccess.Entry entry : storages) {
            if (remaining <= 0) {
                break;
            }
            if (entry.extract()) {
                long moved = ((EnergyResourceStorage) entry.storage()).extract(entry.limit().allowOut(remaining), simulate);
                if (!simulate) {
                    entry.limit().spentOut(moved);
                }
                remaining -= moved;
            }
        }
        return clamp(maxExtract - remaining);
    }

    @Override
    public int getEnergyStored() {
        return clamp(storages.stream().mapToLong(e -> ((EnergyResourceStorage) e.storage()).stored()).sum());
    }

    @Override
    public int getMaxEnergyStored() {
        return clamp(storages.stream().mapToLong(e -> ((EnergyResourceStorage) e.storage()).capacity()).sum());
    }

    @Override
    public boolean canExtract() {
        return storages.stream().anyMatch(FaceAccess.Entry::extract);
    }

    @Override
    public boolean canReceive() {
        return storages.stream().anyMatch(FaceAccess.Entry::insert);
    }
}
