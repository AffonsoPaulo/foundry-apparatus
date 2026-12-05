package dev.affonso.foundryapparatus.platform.neoforge.api.v1;

import dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.capabilities.BlockCapability;

/**
 * Ties an {@link ExternalConnectorBridge} to a NeoForge block capability (spec 004 §3.3). An addon binds, for its resource
 * type, the capability other mods query (for example Mekanism's chemical handler) and how to build the handler:
 *
 * <pre>{@code
 * registrar.bindConnector(MANA, NeoForgeConnectorBindings.forCapability(ManaCapabilities.BLOCK,
 *         connections -> new ManaHandler(connections)));
 * }</pre>
 *
 * Provisional before 1.0: machines expose these capabilities once the first bridge (Mekanism) wires them.
 */
public final class NeoForgeConnectorBindings {

    private NeoForgeConnectorBindings() {
    }

    /** A bridge answering {@code capability} with the handler {@code factory} builds for a face's connections. */
    public static <T> CapabilityBridge<T> forCapability(BlockCapability<T, Direction> capability,
            Function<List<ExternalConnectorBridge.Connection>, T> factory) {
        return new CapabilityBridge<>(Objects.requireNonNull(capability, "capability"), Objects.requireNonNull(factory, "factory"));
    }

    /**
     * A bridge bound to one NeoForge capability.
     *
     * @param capability what other mods query
     * @param factory builds the handler for a face
     */
    public record CapabilityBridge<T>(BlockCapability<T, Direction> capability,
            Function<List<ExternalConnectorBridge.Connection>, T> factory) implements ExternalConnectorBridge {

        @Override
        public T connect(List<Connection> connections) {
            return factory.apply(List.copyOf(connections));
        }
    }
}
