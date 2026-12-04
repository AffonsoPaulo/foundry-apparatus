package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.model.XpFluidSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.mod.block.FaceAccess;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.platform.neoforge.capability.ApparatusFluidHandler;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Experience storages as a liquid experience fluid for other mods' pipes: whole points only, at the fluid's rate. The test
 * datapack tags water as {@code c:experience}, standing in for an experience mod.
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class XpFluidGameTests {

    private static final BlockPos POS = new BlockPos(1, 1, 1);

    /** Water at 20 mB per point; lava at 5 mB per point through 'rates'. */
    private static final XpFluidSpec WATER = new XpFluidSpec(true, Optional.of(Identifier.parse("minecraft:water")),
            List.of(new ResourceRef(Identifier.parse("minecraft:lava"), false, null)), 20, Map.of(Identifier.parse("minecraft:lava"), 5));

    private XpFluidGameTests() {
    }

    private static IFluidHandler handler(XpResourceStorage storage, boolean insert, boolean extract) {
        return ApparatusFluidHandler.of(List.of(), List.of(new FaceAccess.Entry(storage, insert, extract)));
    }

    @GameTest(template = "empty_3x3x3")
    public static void onlyWholePointsMoveAndSimulationMatches(GameTestHelper helper) {
        XpResourceStorage storage = new XpResourceStorage("xp", StorageSlotSpec.Direction.BOTH, 10, WATER);
        IFluidHandler fluid = handler(storage, true, true);
        helper.assertTrue(fluid.getTanks() == 1 && fluid.getTankCapacity(0) == 200, "10 points hold 200 mB of water");
        helper.assertTrue(fluid.fill(new FluidStack(Fluids.WATER, 30), FluidAction.SIMULATE) == 20, "30 mB: only one whole point (20 mB)");
        helper.assertTrue(storage.points() == 0, "a simulation changes nothing");
        helper.assertTrue(fluid.fill(new FluidStack(Fluids.WATER, 30), FluidAction.EXECUTE) == 20 && storage.points() == 1,
                "the real fill takes exactly what the simulation said");
        helper.assertTrue(fluid.fill(new FluidStack(Fluids.WATER, 19), FluidAction.EXECUTE) == 0, "less than a point takes nothing");
        helper.assertTrue(fluid.fill(new FluidStack(Fluids.LAVA, 12), FluidAction.EXECUTE) == 10 && storage.points() == 3,
                "lava has its own rate: 12 mB at 5 mB per point is 2 points (10 mB)");
        helper.assertTrue(fluid.fill(new FluidStack(Fluids.WATER, 10_000), FluidAction.EXECUTE) == 140 && storage.points() == 10,
                "the storage fills up to its capacity and no further");
        FluidStack shown = fluid.getFluidInTank(0);
        helper.assertTrue(shown.getFluid().isSame(Fluids.WATER) && shown.getAmount() == 200, "10 points show as 200 mB of water: " + shown);
        helper.assertTrue(fluid.drain(new FluidStack(Fluids.LAVA, 100), FluidAction.EXECUTE).isEmpty(), "it only gives its output fluid");
        FluidStack sim = fluid.drain(new FluidStack(Fluids.WATER, 50), FluidAction.SIMULATE);
        FluidStack real = fluid.drain(new FluidStack(Fluids.WATER, 50), FluidAction.EXECUTE);
        helper.assertTrue(sim.getAmount() == 40 && real.getAmount() == 40 && storage.points() == 8,
                "50 mB asked: 2 whole points (40 mB) leave, in simulation and for real");
        FluidStack rest = fluid.drain(1000, FluidAction.EXECUTE);
        helper.assertTrue(rest.getAmount() == 160 && storage.points() == 0, "the rest drains to zero: " + rest.getAmount());
        helper.succeed();
    }

    @GameTest(template = "empty_3x3x3")
    public static void directionAndNoneDecideWhatPipesReach(GameTestHelper helper) {
        XpResourceStorage out = new XpResourceStorage("xp", StorageSlotSpec.Direction.OUT, 10, WATER);
        out.insert(5, false);
        var access = FaceAccess.of(Identifier.parse("example:fluid_mixer"), null, new SideConfigMatrix(Map.of(), List.of("xp"), true),
                List.of(out));
        IFluidHandler fluid = ApparatusFluidHandler.of(List.of(),
                access.of(XpResourceStorage.class));
        helper.assertTrue(fluid.fill(new FluidStack(Fluids.WATER, 100), FluidAction.EXECUTE) == 0, "an output storage takes nothing");
        helper.assertTrue(fluid.drain(new FluidStack(Fluids.WATER, 100), FluidAction.EXECUTE).getAmount() == 100, "but gives its points");
        XpResourceStorage hidden = new XpResourceStorage("xp", StorageSlotSpec.Direction.BOTH, 10, XpFluidSpec.NONE);
        var none = FaceAccess.of(Identifier.parse("example:fluid_mixer"), null, new SideConfigMatrix(Map.of(), List.of("xp"), true),
                List.of(hidden));
        helper.assertTrue(none.entries().isEmpty(), "'fluid': 'none' hides the storage from pipes");
        helper.succeed();
    }

    /** The example mixer's experience storage uses the default: the c:experience tag (water, in the test datapack). */
    @GameTest(template = "empty_3x3x3")
    public static void theDefaultUsesTheExperienceTag(GameTestHelper helper) {
        helper.setBlock(POS, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("example:fluid_mixer")));
        SingleApparatusBlockEntity entity = (SingleApparatusBlockEntity) helper.getBlockEntity(POS);
        XpResourceStorage xp = (XpResourceStorage) entity.instance().orElseThrow().storage("xp").orElseThrow();
        xp.insert(3, false);
        IFluidHandler fluid = helper.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, helper.absolutePos(POS), null);
        helper.assertTrue(fluid != null, "the mixer exposes fluids");
        boolean listed = false;
        for (int i = 0; i < fluid.getTanks(); i++) {
            FluidStack in = fluid.getFluidInTank(i);
            listed |= in.getFluid().isSame(Fluids.WATER) && in.getAmount() == 60;
        }
        helper.assertTrue(listed, "3 points show as 60 mB of the tagged fluid");
        FluidStack drained = fluid.drain(new FluidStack(Fluids.WATER, 1000), FluidAction.EXECUTE);
        helper.assertTrue(drained.getAmount() == 60 && xp.points() == 0, "pipes drain the points as the tagged fluid: " + drained.getAmount());
        helper.succeed();
    }
}
