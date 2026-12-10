package dev.affonso.foundryapparatus.platform;

import java.util.Objects;

/**
 * Loader-specific services used by the shared Minecraft code.
 *
 * <p>Each loader entrypoint installs its implementation once, before any shared code runs. Implementations
 * of other loaders are excluded from the target build by source path, so neither versioned comments nor
 * per-loader resource files are needed.
 */
public interface PlatformServices {

    /** Short loader name, for example {@code neoforge}. */
    String platformName();

    /** Whether a mod with the given id is loaded. */
    boolean isModLoaded(String modId);

    /** Opens a menu whose client half is built from extra opening data written by {@code extraData}. */
    void openMenu(net.minecraft.server.level.ServerPlayer player, net.minecraft.world.MenuProvider provider,
            java.util.function.Consumer<net.minecraft.network.RegistryFriendlyByteBuf> extraData);

    /** Sends a play payload to one player. */
    void sendToPlayer(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.network.protocol.common.custom.CustomPacketPayload payload);

    /**
     * Pours a fluid container into a machine tank ({@code fillTank}) or fills it from the tank, the way buckets work
     * everywhere: whole containers only, extra filled containers go to the player's inventory. Returns the new cursor
     * stack, or empty when nothing moved.
     */
    java.util.Optional<net.minecraft.world.item.ItemStack> interactTank(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.item.ItemStack carried, dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage tank,
            boolean fillTank);

    /** Tells pipes and cables that what a block exposes changed (storages appeared, side configuration changed). */
    void invalidateCapabilities(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos);

    /**
     * Moves one storage's contents out to ({@code eject}) or in from the block next to {@code side}, through the
     * storage's automation entry (directions, gates and budget apply). Returns whether anything moved.
     */
    boolean autoTransfer(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, net.minecraft.core.Direction side,
            dev.affonso.foundryapparatus.core.api.Identifier machineId, dev.affonso.foundryapparatus.mod.block.FaceAccess.Entry entry,
            boolean eject);

    /**
     * Automatic eject and pull through the hatches of one formed structure: {@code structure} is the formed structure,
     * {@code next} the per-hatch game time it may next try (kept by the machine). Returns the earliest game time any
     * hatch may try again ({@code Long.MAX_VALUE} when the structure has no automatic hatch).
     */
    long hatchAutoTransfer(net.minecraft.server.level.ServerLevel level, dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly structure,
            java.util.Map<Long, Long> next);

    /** Every loaded mod, id to version, in id order. */
    java.util.SortedMap<String, String> loadedMods();

    /**
     * JSON of the loader's ingredient matching items (an id or {@code #tag}) with data components: partial match, or
     * exact when {@code strict}.
     */
    com.google.gson.JsonObject componentIngredient(String items, com.google.gson.JsonObject components, boolean strict);

    /** Effective configuration values (published defaults until the loader's configuration is loaded). */
    RuntimeSettings settings();

    /** The fluid a container item holds and how much, in mB (a bucket, a tank item); empty when it holds none. */
    java.util.Optional<java.util.Map.Entry<net.minecraft.world.level.material.Fluid, Integer>> fluidIn(net.minecraft.world.item.ItemStack stack);

    /**
     * Puts up to {@code amount} FE into the item's energy (another mod's battery, tool or armour), or simulates it;
     * returns how much it took (0 for an item that holds no energy or takes none).
     */
    default long chargeItem(net.minecraft.world.item.ItemStack stack, long amount, boolean simulate) {
        return 0;
    }

    /** A stand-in player acting for a machine's owner (the loader's fake player), for protection checks. */
    net.minecraft.server.level.ServerPlayer actingPlayer(net.minecraft.server.level.ServerLevel level, java.util.UUID owner);

    /** Whether the loader's block-break event lets {@code player} break the block (protection mods may cancel it). */
    boolean mayBreak(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state);

    /**
     * Sets the block as {@code player} would place it: the loader's place event fires afterwards and, if a protection
     * mod cancels it, the previous block is restored. Returns whether the placement stayed.
     */
    boolean placeAs(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state);

    /** A block's extra light level kept by the loader with the chunk (0 when none or unreadable). */
    int dynamicLight(net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos);

    /** Sets ({@code 1..15}) or removes ({@code 0}) a block's extra light level; the loader saves it and syncs clients. */
    void setDynamicLight(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, int light);

    /** Whether the running server is a dedicated server (false on the client and in single player). */
    boolean isDedicatedServer();

    /** The implementation installed by the running loader. */
    static PlatformServices get() {
        PlatformServices services = Holder.instance;
        if (services == null) {
            throw new IllegalStateException("PlatformServices accessed before the loader entrypoint installed it");
        }
        return services;
    }

    /** Called once by the loader entrypoint. */
    static void install(PlatformServices services) {
        Objects.requireNonNull(services, "services");
        synchronized (Holder.class) {
            if (Holder.instance != null) {
                throw new IllegalStateException("PlatformServices already installed");
            }
            Holder.instance = services;
        }
    }

    /** Storage for the installed implementation. */
    final class Holder {
        private static volatile PlatformServices instance;

        private Holder() {
        }
    }
}
