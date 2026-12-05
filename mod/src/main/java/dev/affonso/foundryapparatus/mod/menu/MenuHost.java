package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import java.util.Map;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * What a machine screen talks to on the server: a placed machine block, or a machine that lives in the level without a
 * block of its own. The screen only reads and changes the machine through this.
 */
public interface MenuHost {

    /** The machine this host runs. */
    Identifier definitionId();

    /** The runtime instance, empty while it cannot be built. */
    Optional<ApparatusInstance> instance();

    /** The level the machine is in, or null before it is placed. */
    @Nullable
    Level menuLevel();

    /** Where the screen is used from when no particular block was clicked (a placed machine's own position). */
    net.minecraft.core.BlockPos menuPos();

    /** Whether the machine still exists where the screen was opened (not broken, not unloaded, not replaced). */
    boolean present();

    /** Whether the machine may run and be used now (a multiblock only while formed and loaded). */
    boolean running();

    /** Something inside changed: save it. */
    void markChanged();

    /** The screen's title. */
    Component menuTitle();

    /** The side configuration shown on the screen, per storage; empty when the machine has none. */
    default Optional<Map<String, Map<RelativeFace, SideMode>>> sideModes() {
        return Optional.empty();
    }

    /** Changes the mode of several storages on one face, all or nothing. */
    default boolean setSides(RelativeFace face, Map<String, SideMode> modes) {
        return false;
    }

    /** Whether the machine hears redstone at all (placed blocks do; item machines and structures do not). */
    default boolean hearsRedstone() {
        return false;
    }

    /** The redstone control mode in effect. */
    default dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode redstoneMode() {
        return dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode.IGNORE;
    }

    /** Changes the redstone control mode; false when refused. */
    default boolean setRedstoneMode(dev.affonso.foundryapparatus.core.model.ProcessingRules.RedstoneMode mode) {
        return false;
    }

    /** Whether a storage ejects or pulls by itself now. */
    default dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto auto(String storageId) {
        return dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto.OFF;
    }

    /** Turns automatic eject and pull of several storages on or off, all or nothing. */
    default boolean setAuto(Map<String, dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix.Auto> values) {
        return false;
    }

    /** Puts every side back to the machine's defaults. */
    default boolean resetSides() {
        return false;
    }

    /** The viewer's inventory slot the screen locks (an item machine's own slot), or -1. */
    default int lockedSlot() {
        return -1;
    }

    /** Whether {@code player}, who used the machine at {@code pos}, can still use its screen. */
    default boolean reachable(net.minecraft.world.entity.player.Player player, net.minecraft.core.BlockPos pos) {
        double reach = instance().map(i -> i.definition().interaction().maxDistance())
                .orElse(dev.affonso.foundryapparatus.core.model.InteractionRules.DEFAULT.maxDistance());
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= reach * reach;
    }

    /** Whether the screen may put {@code incoming} into the machine (beyond the storages' own rules). */
    default boolean accepts(net.minecraft.world.item.ItemStack incoming) {
        return true;
    }
}
