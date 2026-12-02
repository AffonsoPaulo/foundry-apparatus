package dev.affonso.foundryapparatus.platform.neoforge.capability;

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
 */
public final class ApparatusFluidHandler implements IFluidHandler {

    private final List<FaceAccess.Entry> tanks;

    ApparatusFluidHandler(List<FaceAccess.Entry> tanks) {
        this.tanks = tanks;
    }

    /** One tank, for a player's bucket or container interaction in a menu. */
    public static ApparatusFluidHandler single(FluidResourceStorage tank, boolean insert, boolean extract) {
        return new ApparatusFluidHandler(List.of(new FaceAccess.Entry(tank, insert, extract)));
    }

    private FluidResourceStorage tank(int index) {
        return (FluidResourceStorage) tanks.get(index).storage();
    }

    private static int toInt(long millibuckets) {
        return (int) Math.min(Integer.MAX_VALUE, millibuckets);
    }

    @Override
    public int getTanks() {
        return tanks.size();
    }

    @Override
    public FluidStack getFluidInTank(int index) {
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
        return index < 0 || index >= tanks.size() ? 0 : toInt(FluidUnits.toMillibucketsFloor(tank(index).capacityDroplets()));
    }

    @Override
    public boolean isFluidValid(int index, FluidStack stack) {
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
                long accepted = ((FluidResourceStorage) entry.storage()).insert(variant, remaining, action.simulate());
                filled += accepted;
                remaining -= accepted;
            }
        }
        return toInt(FluidUnits.toMillibucketsFloor(filled));
    }

    @Override
    public FluidStack drain(FluidStack resource, FluidAction action) {
        if (resource.isEmpty()) {
            return FluidStack.EMPTY;
        }
        FluidVariant wanted = MinecraftVariants.toVariant(resource.getFluid());
        return drain(wanted, FluidUnits.fromMillibuckets(resource.getAmount()), action);
    }

    @Override
    public FluidStack drain(int maxDrain, FluidAction action) {
        for (FaceAccess.Entry entry : tanks) {
            FluidResourceStorage tank = (FluidResourceStorage) entry.storage();
            if (entry.extract() && tank.fluid().isPresent()) {
                return drain(tank.fluid().get(), FluidUnits.fromMillibuckets(maxDrain), action);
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
                if (take > 0) {
                    drained += tank.extract(fluid::equals, take, action.simulate());
                }
            }
        }
        int millibuckets = toInt(FluidUnits.toMillibucketsFloor(drained));
        return millibuckets == 0 ? FluidStack.EMPTY
                : MinecraftVariants.fluid(fluid).map(f -> new FluidStack(f, millibuckets)).orElse(FluidStack.EMPTY);
    }
}
