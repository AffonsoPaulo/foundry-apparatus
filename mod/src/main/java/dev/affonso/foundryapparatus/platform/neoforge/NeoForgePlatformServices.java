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
        if (player.connection != null && player.connection.hasChannel(payload.type())) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player, payload); // fake and test players have no channel
        }
    }

    @Override
    public java.util.Optional<net.minecraft.world.item.ItemStack> interactTank(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.item.ItemStack carried, dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage tank,
            boolean fillTank) {
        net.neoforged.neoforge.fluids.capability.IFluidHandler handler =
                dev.affonso.foundryapparatus.platform.neoforge.capability.ApparatusFluidHandler.single(tank, fillTank, !fillTank);
        net.neoforged.neoforge.items.IItemHandler inventory = new net.neoforged.neoforge.items.wrapper.PlayerMainInvWrapper(player.getInventory());
        net.neoforged.neoforge.fluids.FluidActionResult result = fillTank
                ? net.neoforged.neoforge.fluids.FluidUtil.tryEmptyContainerAndStow(carried, handler, inventory, Integer.MAX_VALUE, player, true)
                : net.neoforged.neoforge.fluids.FluidUtil.tryFillContainerAndStow(carried, handler, inventory, Integer.MAX_VALUE, player, true);
        return result.isSuccess() ? java.util.Optional.of(result.getResult()) : java.util.Optional.empty();
    }

    @Override
    public void invalidateCapabilities(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        level.invalidateCapabilities(pos);
    }

    @Override
    public long hatchAutoTransfer(net.minecraft.server.level.ServerLevel level, dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly structure,
            java.util.Map<Long, Long> next) {
        return dev.affonso.foundryapparatus.platform.neoforge.capability.HatchCapabilities.autoTransfer(level, structure, next);
    }

    @Override
    public boolean autoTransfer(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, net.minecraft.core.Direction side,
            dev.affonso.foundryapparatus.core.api.Identifier machineId, dev.affonso.foundryapparatus.mod.block.FaceAccess.Entry entry,
            boolean eject) {
        return dev.affonso.foundryapparatus.platform.neoforge.capability.AutoTransfer.move(level, pos, side, machineId, entry, eject);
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

    @Override
    public dev.affonso.foundryapparatus.platform.RuntimeSettings settings() {
        return dev.affonso.foundryapparatus.platform.neoforge.config.FoundryConfig.settings();
    }

    @Override
    public net.minecraft.server.level.ServerPlayer actingPlayer(net.minecraft.server.level.ServerLevel level, java.util.UUID owner) {
        return net.neoforged.neoforge.common.util.FakePlayerFactory.get(level, new com.mojang.authlib.GameProfile(owner, "[FoundryApparatus]"));
    }

    @Override
    public boolean mayBreak(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        return !net.neoforged.neoforge.common.CommonHooks.fireBlockBreak(level, net.minecraft.world.level.GameType.SURVIVAL, player, pos, state)
                .isCanceled();
    }

    @Override
    public boolean placeAs(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        var before = net.neoforged.neoforge.common.util.BlockSnapshot.create(level.dimension(), level, pos);
        if (!level.setBlock(pos, state, net.minecraft.world.level.block.Block.UPDATE_ALL)) {
            return false;
        }
        if (net.neoforged.neoforge.event.EventHooks.onBlockPlace(player, before, net.minecraft.core.Direction.UP)) {
            before.restore(net.minecraft.world.level.block.Block.UPDATE_ALL);
            return false;
        }
        return true;
    }

    @Override
    public int dynamicLight(net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos) {
        var manager = level.getAuxLightManager(pos);
        return manager == null ? 0 : manager.getLightAt(pos);
    }

    @Override
    public void setDynamicLight(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, int light) {
        var manager = level.getAuxLightManager(pos);
        if (manager == null) {
            return;
        }
        if (light <= 0) {
            manager.removeLightAt(pos);
        } else {
            manager.setLightAt(pos, Math.min(15, light));
        }
        level.getLightEngine().checkBlock(pos);
    }

    @Override
    public boolean isDedicatedServer() {
        return net.neoforged.fml.loading.FMLEnvironment.dist.isDedicatedServer();
    }

    @Override
    public long chargeItem(net.minecraft.world.item.ItemStack stack, long amount, boolean simulate) {
        net.neoforged.neoforge.energy.IEnergyStorage energy = stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM);
        if (energy == null || !energy.canReceive() || amount <= 0) {
            return 0;
        }
        return Math.max(0, energy.receiveEnergy((int) Math.min(Integer.MAX_VALUE, amount), simulate));
    }

    @Override
    public java.util.Optional<java.util.Map.Entry<net.minecraft.world.level.material.Fluid, Integer>> fluidIn(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty()) {
            return java.util.Optional.empty();
        }
        return net.neoforged.neoforge.fluids.FluidUtil.getFluidContained(stack).filter(f -> !f.isEmpty())
                .map(f -> java.util.Map.entry(f.getFluid(), f.getAmount()));
    }
}
