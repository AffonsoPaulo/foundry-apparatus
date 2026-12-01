package dev.affonso.foundryapparatus.mod.client;

import java.util.function.Function;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluid;

/** How a fluid is drawn in a gauge: its still texture (block atlas) and tint. The loader's client entrypoint installs it. */
public final class FluidLook {

    public record Look(ResourceLocation sprite, int tint) {
    }

    private static volatile Function<Fluid, Look> provider = fluid -> new Look(ResourceLocation.withDefaultNamespace("block/water_still"), 0xFF3F76E4);

    private FluidLook() {
    }

    public static void install(Function<Fluid, Look> lookProvider) {
        provider = lookProvider;
    }

    public static Look of(Fluid fluid) {
        return provider.apply(fluid);
    }
}
