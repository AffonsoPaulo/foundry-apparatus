package dev.affonso.foundryapparatus.compat.mekanism;

import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import mekanism.api.Action;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;

/** The Mekanism side of {@link MekanismGameTests}: only loaded when Mekanism is. Returns a problem, or "" when all is well. */
final class MekanismProbe {

    private MekanismProbe() {
    }

    private static ChemicalStack stack(String path, long amount) {
        return new ChemicalStack(MekanismAPI.CHEMICAL_REGISTRY.getHolder(ResourceLocation.fromNamespaceAndPath("mekanism", path)).orElseThrow(), amount);
    }

    private static IChemicalHandler handler(GameTestHelper helper, BlockPos pos, Direction side) {
        return helper.getLevel().getCapability(MekanismConnector.CHEMICAL, pos, side);
    }

    static String fillAndDrain(GameTestHelper helper, BlockPos pos, Direction side, ExtensionResourceStorage gas, ExtensionResourceStorage sealed) {
        IChemicalHandler h = handler(helper, pos, side);
        if (h == null) {
            return "no chemical handler on " + side;
        }
        if (h.getChemicalTanks() != 1) {
            return "only the exposed storage is offered: " + h.getChemicalTanks() + " tanks";
        }
        ChemicalStack simulated = h.insertChemical(0, stack("oxygen", 600), Action.SIMULATE);
        if (!simulated.isEmpty() || gas.amount() != 0) {
            return "a simulation fits all and changes nothing: " + simulated + ", " + gas.amount();
        }
        ChemicalStack left = h.insertChemical(0, stack("oxygen", 1500), Action.EXECUTE);
        if (left.getAmount() != 500 || gas.amount() != 1000) {
            return "fills to the 1000 mB capacity: left " + left.getAmount() + ", stored " + gas.amount();
        }
        if (h.getChemicalInTank(0).getAmount() != 1000 || h.getChemicalTankCapacity(0) != 1000) {
            return "the tank reads back: " + h.getChemicalInTank(0) + " / " + h.getChemicalTankCapacity(0);
        }
        if (h.extractChemical(0, 400, Action.EXECUTE).getAmount() != 400 || gas.amount() != 600) {
            return "drains 400: " + gas.amount();
        }
        ChemicalStack hydrogen = h.insertChemical(0, stack("hydrogen", 100), Action.EXECUTE);
        if (hydrogen.getAmount() != 100 || !h.isValid(0, stack("hydrogen", 1))) {
            return "a second chemical is refused while oxygen is in, though the tank could hold it once empty: " + hydrogen;
        }
        if (sealed.amount() != 0) {
            return "the sealed storage was never touched: " + sealed.amount();
        }
        h.setChemicalInTank(0, ChemicalStack.EMPTY);
        if (gas.amount() != 600) {
            return "a direct set is refused: " + gas.amount();
        }
        return "";
    }

    static String faceRules(GameTestHelper helper, BlockPos pos, ExtensionResourceStorage gas) {
        if (handler(helper, pos, Direction.UP) != null) {
            return "the top face is set to none, so it offers no chemical handler";
        }
        IChemicalHandler h = handler(helper, pos, Direction.NORTH);
        if (h == null) {
            return "no chemical handler on north";
        }
        ChemicalStack left = h.insertChemical(0, stack("oxygen", 500), Action.EXECUTE);
        ChemicalStack again = h.insertChemical(0, stack("oxygen", 500), Action.EXECUTE);
        if (gas.amount() != 100 || left.getAmount() != 400 || again.getAmount() != 500) {
            return "100 mB per tick go in: stored " + gas.amount() + ", left " + left.getAmount() + " then " + again.getAmount();
        }
        if (!h.extractChemical(0, 50, Action.EXECUTE).isEmpty() || gas.amount() != 100) {
            return "an input-only storage gives nothing out: " + gas.amount();
        }
        return "";
    }

    static String unknownChemicalStays(GameTestHelper helper, BlockPos pos, Direction side, ExtensionResourceStorage gas) {
        IChemicalHandler h = handler(helper, pos, side);
        if (h == null) {
            return "no chemical handler on " + side;
        }
        if (!h.getChemicalInTank(0).isEmpty()) {
            return "Mekanism can't see a chemical it doesn't know: " + h.getChemicalInTank(0);
        }
        if (!h.extractChemical(0, 100, Action.EXECUTE).isEmpty() || gas.amount() != 200) {
            return "a chemical Mekanism doesn't know is never taken out: " + gas.amount();
        }
        return "";
    }

    static String pipeIn(GameTestHelper helper, BlockPos pos, Direction side, long amount) {
        IChemicalHandler h = handler(helper, pos, side);
        if (h == null) {
            return "no chemical handler on " + side;
        }
        ChemicalStack left = h.insertChemical(stack("oxygen", amount), Action.EXECUTE);
        return left.isEmpty() ? "" : "everything goes in: left " + left;
    }

    static long amountSeen(GameTestHelper helper, BlockPos pos, Direction side) {
        IChemicalHandler h = handler(helper, pos, side);
        return h == null ? -1 : h.getChemicalInTank(0).getAmount();
    }
}
