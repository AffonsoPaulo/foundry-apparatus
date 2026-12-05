package dev.affonso.foundryapparatus.compat.arsnouveau;

import com.hollingsworth.arsnouveau.api.source.ISourceCap;
import com.hollingsworth.arsnouveau.api.source.ISourceTile;
import com.hollingsworth.arsnouveau.setup.registry.CapabilityRegistry;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;

/** The Ars side of {@link ArsNouveauGameTests}: only loaded when Ars Nouveau is. Returns a problem, or "" when all is well. */
final class ArsProbe {

    private ArsProbe() {
    }

    static String fillAndDrain(GameTestHelper helper, BlockPos pos, Direction side, ExtensionResourceStorage source) {
        ISourceCap cap = helper.getLevel().getCapability(CapabilityRegistry.SOURCE_CAPABILITY, pos, side);
        if (cap == null) {
            return "no Source capability on " + side;
        }
        if (cap.receiveSource(600, true) != 600 || source.amount() != 0) {
            return "a simulation fits and changes nothing: " + source.amount();
        }
        if (cap.receiveSource(6000, false) != 5000 || source.amount() != 5000 || cap.getSource() != 5000 || cap.getSourceCapacity() != 5000) {
            return "fills to the 5000 capacity: " + source.amount();
        }
        if (cap.extractSource(1200, false) != 1200 || source.amount() != 3800) {
            return "drains 1200: " + source.amount();
        }
        cap.setSource(0);
        if (source.amount() != 3800) {
            return "a direct set is ignored: " + source.amount();
        }
        // Ars's relays ask with no side
        ISourceCap unsided = helper.getLevel().getCapability(CapabilityRegistry.SOURCE_CAPABILITY, pos, null);
        if (unsided == null || unsided.extractSource(800, false) != 800 || source.amount() != 3000) {
            return "a relay (no side) drains it too: " + source.amount();
        }
        return "";
    }

    static void placeJar(GameTestHelper helper, BlockPos relative, int amount) {
        helper.setBlock(relative, BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("ars_nouveau", "source_jar")));
        ((ISourceTile) helper.getBlockEntity(relative)).setSource(amount);
    }

    static long jarSource(GameTestHelper helper, BlockPos relative) {
        return ((ISourceTile) helper.getBlockEntity(relative)).getSource();
    }
}
