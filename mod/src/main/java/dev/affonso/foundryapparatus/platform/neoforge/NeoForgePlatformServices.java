package dev.affonso.foundryapparatus.platform.neoforge;

import com.google.gson.JsonObject;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import net.neoforged.fml.ModList;

/** NeoForge implementation of {@link PlatformServices}. */
public final class NeoForgePlatformServices implements PlatformServices {

    @Override
    public String platformName() {
        return "neoforge";
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    @Override
    public void openMenu(net.minecraft.server.level.ServerPlayer player, net.minecraft.world.MenuProvider provider,
            java.util.function.Consumer<net.minecraft.network.RegistryFriendlyByteBuf> extraData) {
        player.openMenu(provider, extraData);
    }

    @Override
    public void sendToPlayer(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload);
    }

    @Override
    public void invalidateCapabilities(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        level.invalidateCapabilities(pos);
    }

    @Override
    public java.util.SortedMap<String, String> loadedMods() {
        java.util.SortedMap<String, String> mods = new java.util.TreeMap<>();
        ModList.get().getMods().forEach(m -> mods.put(m.getModId(), m.getVersion().toString()));
        return mods;
    }

    /** NeoForge's {@code neoforge:components} ingredient (same semantics as Foundry component predicates). */
    @Override
    public JsonObject componentIngredient(String items, JsonObject components, boolean strict) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "neoforge:components");
        json.addProperty("items", items);
        json.add("components", components);
        json.addProperty("strict", strict);
        return json;
    }
}
