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

    /** Puts every side back to the machine's defaults. */
    default boolean resetSides() {
        return false;
    }
}
