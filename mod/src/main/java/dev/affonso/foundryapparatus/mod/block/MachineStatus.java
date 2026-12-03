package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.runtime.ApparatusOperationalState;
import java.util.Locale;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/** The operational state a machine shows in the world ({@code status} block property), when its visual changes with it. */
public enum MachineStatus implements StringRepresentable {
    IDLE, RUNNING, PAUSED, ERRORED;

    public static final EnumProperty<MachineStatus> PROPERTY = EnumProperty.create("status", MachineStatus.class);

    public static MachineStatus of(ApparatusOperationalState state) {
        return valueOf(state.name());
    }

    @Override
    public String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
