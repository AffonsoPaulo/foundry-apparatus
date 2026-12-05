package dev.affonso.foundryapparatus.mod.client.visual;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client's access to animated models of a provider mod ({@code visual.skeletal}, spec 003 T024). Nothing here names
 * GeckoLib: the bridge class is created by name, and only when the mod is installed, so a client without it never loads a
 * single GeckoLib class. Nothing is registered either way, so client and server registries never depend on it.
 */
public final class SkeletalModels {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    private static final String BRIDGE = "dev.affonso.foundryapparatus.compat.geckolib.OptionalGeckoLibBridge";

    /** Draws a machine's skeletal model; implemented in the provider's compat package. */
    public interface Bridge {
        /**
         * Draws the model of {@code machine} for its current {@code status}, turned to {@code facing} the way GeckoLib turns
         * its own blocks, starting the animations named for the {@code events} that just arrived. With {@code animate} off
         * (the player's options), the model is drawn holding its current pose. Returns {@code false} when it cannot (the model is not loaded), so the caller
         * draws the fallback instead.
         */
        boolean render(BlockEntity machine, VisualDefinition.Skeletal skeletal, String status, Set<String> events, Direction facing,
                boolean animate, PoseStack pose, MultiBufferSource buffers, int light, int overlay, float partialTick);
    }

    private static volatile Optional<Bridge> bridge = Optional.empty();

    private SkeletalModels() {
    }

    /** Client start: creates the GeckoLib bridge when {@code geckolib} is loaded. A failure only logs: the fallback stays. */
    public static void install(boolean geckoLibLoaded) {
        if (!geckoLibLoaded) {
            return;
        }
        try {
            bridge = Optional.of((Bridge) Class.forName(BRIDGE).getDeclaredConstructor().newInstance());
            dev.affonso.foundryapparatus.mod.visual.SkeletalSupport.activate();
            LOGGER.info("GeckoLib found: machines with a skeletal model draw it");
        } catch (ReflectiveOperationException | LinkageError | ClassCastException failure) {
            LOGGER.warn("GeckoLib is installed but its bridge could not start; skeletal models use their fallback", failure);
        }
    }

    public static Optional<Bridge> bridge() {
        return bridge;
    }

    /** Whether this client draws skeletal models at all. */
    public static boolean active() {
        return bridge.isPresent();
    }
}
