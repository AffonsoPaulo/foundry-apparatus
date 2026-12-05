package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import java.util.Optional;

import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.List;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/**
 * The fluid storages one face exposes, as NeoForge tanks in whole millibuckets (storages keep droplets internally:
 * 81 per mB). Fluid data components are phase-gated and ignored here.
 *
 * <p>Experience storages follow the fluid tanks as liquid experience: they keep points, and only whole points move, at the
 * fluid's rate in mB per point ({@link XpFluids}). A fill of 30 mB at 20 mB per point takes 20 mB; nothing is rounded up,
 * and a simulated transfer returns exactly what the real one does.
 */
public final class ApparatusFluidHandler implements IFluidHandler {

    private final List<FaceAccess.Entry> tanks;
    private final List<FaceAccess.Entry> xp;

    ApparatusFluidHandler(List<FaceAccess.Entry> tanks) {
        this(tanks, List.of());
    }

    ApparatusFluidHandler(List<FaceAccess.Entry> tanks, List<FaceAccess.Entry> xp) {
        this.tanks = tanks;
        this.xp = xp;
    }

    /** The handler a face with these fluid tanks and experience storages exposes (the capability's own construction). */
    public static ApparatusFluidHandler of(List<FaceAccess.Entry> tanks, List<FaceAccess.Entry> xp) {
        return new ApparatusFluidHandler(tanks, xp);
    }

    /** One tank, for a player's bucket or container interaction in a menu. */
    public static ApparatusFluidHandler single(FluidResourceStorage tank, boolean insert, boolean extract) {
        return new ApparatusFluidHandler(List.of(new FaceAccess.Entry(tank, insert, extract)));
    }

    /** Points times a rate in mB, saturating instead of overflowing. */
    private static long times(long points, int rate) {
        return points > Long.MAX_VALUE / rate ? Long.MAX_VALUE : points * rate;
    }

    private static XpResourceStorage xpStorage(FaceAccess.Entry entry) {
        return (XpResourceStorage) entry.storage();
    }

    private FluidResourceStorage tank(int index) {
        return (FluidResourceStorage) tanks.get(index).storage();
    }

    private static int toInt(long millibuckets) {
        return (int) Math.min(Integer.MAX_VALUE, millibuckets);
    }

    @Override
    public int getTanks() {
        return tanks.size() + xp.size();
    }

    /** The experience entry at a tank index past the fluid tanks, if any. */
    private Optional<FaceAccess.Entry> xpAt(int index) {
        int i = index - tanks.size();
        return i >= 0 && i < xp.size() ? Optional.of(xp.get(i)) : Optional.empty();
    }

    @Override
    public FluidStack getFluidInTank(int index) {
        Optional<FaceAccess.Entry> experience = xpAt(index);
        if (experience.isPresent()) {
            XpResourceStorage storage = xpStorage(experience.get());
            return XpFluids.output(storage.fluid()).map(fluid -> {
                long mb = times(storage.points(), XpFluids.rate(storage.fluid(), fluid));
                return mb > 0 ? new FluidStack(fluid, toInt(mb)) : FluidStack.EMPTY;
            }).orElse(FluidStack.EMPTY);
        }
        if (index < 0 || index >= tanks.size()) {
            return FluidStack.EMPTY;
        }
        FluidResourceStorage tank = tank(index);
        int millibuckets = toInt(FluidUnits.toMillibucketsFloor(tank.droplets()));
        return tank.fluid().flatMap(MinecraftVariants::fluid).filter(f -> millibuckets > 0)
                .map(fluid -> new FluidStack(fluid, millibuckets)).orElse(FluidStack.EMPTY);
    }

    @Override
    public int getTankCapacity(int index) {
        Optional<FaceAccess.Entry> experience = xpAt(index);
        if (experience.isPresent()) {
            XpResourceStorage storage = xpStorage(experience.get());
            int rate = XpFluids.output(storage.fluid()).map(f -> XpFluids.rate(storage.fluid(), f)).orElse(storage.fluid().millibucketsPerPoint());
            return toInt(times(Math.max(storage.capacity(), storage.points()), rate));
        }
        // never below what is stored (over-full after a capacity upgrade came out)
        return index < 0 || index >= tanks.size() ? 0
                : toInt(FluidUnits.toMillibucketsFloor(Math.max(tank(index).capacityDroplets(), tank(index).droplets())));
    }

    @Override
    public boolean isFluidValid(int index, FluidStack stack) {
        Optional<FaceAccess.Entry> experience = xpAt(index);
        if (experience.isPresent()) {
            return experience.get().insert() && XpFluids.accepts(xpStorage(experience.get()).fluid(), stack.getFluid());
        }
        return index >= 0 && index < tanks.size() && tanks.get(index).insert() && tank(index).accepts(MinecraftVariants.toVariant(stack.getFluid()));
    }

    @Override
    public int fill(FluidStack resource, FluidAction action) {
        if (resource.isEmpty()) {
            return 0;
        }
        FluidVariant variant = MinecraftVariants.toVariant(resource.getFluid());
        long remaining = FluidUnits.fromMillibuckets(resource.getAmount());
        long filled = 0;
        for (FaceAccess.Entry entry : tanks) {
            if (remaining <= 0) {
                break;
            }
            if (entry.insert()) {
                long allowed = entry.limit().allowIn(FluidUnits.toMillibucketsFloor(remaining)) * FluidUnits.DROPLETS_PER_MB;
                long accepted = ((FluidResourceStorage) entry.storage()).insert(variant, Math.min(remaining, allowed), action.simulate());
                if (action.execute()) {
                    entry.limit().spentIn(FluidUnits.toMillibucketsFloor(accepted));
                }
                filled += accepted;
                remaining -= accepted;
            }
        }
        long millibuckets = FluidUnits.toMillibucketsFloor(filled);
        long left = resource.getAmount() - millibuckets;
        for (FaceAccess.Entry entry : xp) {
            if (left <= 0) {
                break;
            }
            XpResourceStorage storage = xpStorage(entry);
            if (entry.insert() && XpFluids.accepts(storage.fluid(), resource.getFluid())) {
                int rate = XpFluids.rate(storage.fluid(), resource.getFluid());
                long points = storage.insert(entry.limit().allowIn(left / rate), action.simulate()); // whole points only
                if (action.execute()) {
                    entry.limit().spentIn(points);
                }
                millibuckets += points * rate;
                left -= points * rate;
            }
        }
        return toInt(millibuckets);
    }

    @Override
    public FluidStack drain(FluidStack resource, FluidAction action) {
        if (resource.isEmpty()) {
            return FluidStack.EMPTY;
        }
        FluidVariant wanted = MinecraftVariants.toVariant(resource.getFluid());
        FluidStack fromTanks = drain(wanted, FluidUnits.fromMillibuckets(resource.getAmount()), action);
        if (!fromTanks.isEmpty()) {
            return fromTanks;
        }
        return drainXp(resource.getFluid(), resource.getAmount(), action);
    }

    /** Drains whole points of experience as the given fluid, from the storages whose output it is. */
    private FluidStack drainXp(net.minecraft.world.level.material.Fluid fluid, long millibuckets, FluidAction action) {
        long drained = 0;
        for (FaceAccess.Entry entry : xp) {
            XpResourceStorage storage = xpStorage(entry);
            if (!entry.extract() || XpFluids.output(storage.fluid()).filter(fluid::isSame).isEmpty()) {
                continue;
            }
            int rate = XpFluids.rate(storage.fluid(), fluid);
            long points = storage.extract(entry.limit().allowOut((millibuckets - drained) / rate), action.simulate());
            if (action.execute()) {
                entry.limit().spentOut(points);
            }
            drained += points * rate;
        }
        return drained == 0 ? FluidStack.EMPTY : new FluidStack(fluid, toInt(drained));
    }

    @Override
    public FluidStack drain(int maxDrain, FluidAction action) {
        for (FaceAccess.Entry entry : tanks) {
            FluidResourceStorage tank = (FluidResourceStorage) entry.storage();
            if (entry.extract() && tank.fluid().isPresent()) {
                return drain(tank.fluid().get(), FluidUnits.fromMillibuckets(maxDrain), action);
            }
        }
        for (FaceAccess.Entry entry : xp) {
            XpResourceStorage storage = xpStorage(entry);
            Optional<net.minecraft.world.level.material.Fluid> out = XpFluids.output(storage.fluid());
            if (entry.extract() && storage.points() > 0 && out.isPresent()) {
                return drainXp(out.get(), maxDrain, action);
            }
        }
        return FluidStack.EMPTY;
    }

    /** Drains whole millibuckets only, so nothing is lost to rounding. */
    private FluidStack drain(FluidVariant fluid, long droplets, FluidAction action) {
        long wanted = droplets - droplets % FluidUnits.DROPLETS_PER_MB;
        long drained = 0;
        for (FaceAccess.Entry entry : tanks) {
            if (drained >= wanted) {
                break;
            }
            if (entry.extract()) {
                FluidResourceStorage tank = (FluidResourceStorage) entry.storage();
                long available = tank.fluid().filter(fluid::equals).map(f -> tank.droplets()).orElse(0L);
                long take = Math.min(wanted - drained, available - available % FluidUnits.DROPLETS_PER_MB);
                take = Math.min(take, entry.limit().allowOut(take / FluidUnits.DROPLETS_PER_MB) * FluidUnits.DROPLETS_PER_MB);
                if (take > 0) {
                    long moved = tank.extract(fluid::equals, take, action.simulate());
                    if (action.execute()) {
                        entry.limit().spentOut(FluidUnits.toMillibucketsFloor(moved));
                    }
                    drained += moved;
                }
            }
        }
        int millibuckets = toInt(FluidUnits.toMillibucketsFloor(drained));
        return millibuckets == 0 ? FluidStack.EMPTY
                : MinecraftVariants.fluid(fluid).map(f -> new FluidStack(f, millibuckets)).orElse(FluidStack.EMPTY);
    }
}
