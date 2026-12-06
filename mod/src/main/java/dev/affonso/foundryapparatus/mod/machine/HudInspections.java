package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot;
import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot.Resource;
import dev.affonso.foundryapparatus.core.integration.HudSnapshotBuilder;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * The server side of inspection HUDs (spec 004 T019), with no HUD mod's types so it can be tested on its own: which
 * machine a looked-at block belongs to, its {@link HudInspectionSnapshot}, a short shared cache per block and a request
 * cap per player.
 */
public final class HudInspections {

    /** Why a request did or didn't get data. */
    public enum Outcome { SENT, NOT_A_MACHINE, OUT_OF_REACH, OUT_OF_SIGHT, RATE_LIMITED }

    public record Result(Outcome outcome, Optional<byte[]> data) {
    }

    private record Cached(long gameTime, byte[] data) {
    }

    private record Key(ResourceKey<Level> level, long pos) {
    }

    private static final int MAX_CACHED = 512;
    private static final Map<Key, Cached> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Cached> eldest) {
            return size() > MAX_CACHED;
        }
    };
    private static final Map<UUID, long[]> REQUESTS = new HashMap<>(); // {window start tick, count}

    private HudInspections() {
    }

    private static int setting(String key) {
        return PlatformServices.get().settings().integrationLimit(key);
    }

    /** The encoded snapshot of the machine that owns {@code pos}, if the player may see it now. */
    public static synchronized Result inspect(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        if (!level.isLoaded(pos) || !player.canInteractWithBlock(pos, 2.0)) {
            return new Result(Outcome.OUT_OF_REACH, Optional.empty());
        }
        long now = level.getGameTime();
        long[] window = REQUESTS.computeIfAbsent(player.getUUID(), u -> new long[] {now, 0});
        if (now - window[0] >= 20 || now < window[0]) {
            window[0] = now;
            window[1] = 0;
        }
        if (window[1] >= setting("integrations.jade.max_requests_per_second_per_player")) {
            return new Result(Outcome.RATE_LIMITED, Optional.empty());
        }
        window[1]++;
        if (!inSight(player, pos)) { // after the rate limit: each check costs a few ray casts
            return new Result(Outcome.OUT_OF_SIGHT, Optional.empty());
        }
        Key key = new Key(level.dimension(), pos.asLong());
        Cached cached = CACHE.get(key);
        if (cached != null && now - cached.gameTime() >= 0 && now - cached.gameTime() < setting("integrations.jade.cache_ticks")) {
            return new Result(Outcome.SENT, Optional.of(cached.data()));
        }
        Optional<byte[]> data = snapshot(level, pos).map(HudInspectionSnapshot::encode);
        data.ifPresentOrElse(d -> CACHE.put(key, new Cached(now, d)), () -> CACHE.remove(key));
        return new Result(data.isPresent() ? Outcome.SENT : Outcome.NOT_A_MACHINE, data);
    }

    /**
     * Whether the player can see the block: the line from their eyes to the block's center first meets that block (by its
     * outline, so glass and other see-through blocks still block the view, as they do for Jade's own aim).
     */
    /**
     * Whether the player can see the block: from their eyes, a straight line to the block's center or to the middle of one
     * of its faces meets that block first (by outline, so glass and other see-through blocks still block the view).
     */
    static boolean inSight(ServerPlayer player, BlockPos pos) {
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 center = net.minecraft.world.phys.Vec3.atCenterOf(pos);
        if (sees(player, eye, center, pos)) {
            return true;
        }
        for (net.minecraft.core.Direction face : net.minecraft.core.Direction.values()) {
            if (sees(player, eye, center.add(face.getStepX() * 0.49, face.getStepY() * 0.49, face.getStepZ() * 0.49), pos)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sees(ServerPlayer player, net.minecraft.world.phys.Vec3 eye, net.minecraft.world.phys.Vec3 point, BlockPos pos) {
        net.minecraft.world.phys.BlockHitResult hit = player.level().clip(new net.minecraft.world.level.ClipContext(eye, point,
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }

    /** Forgets a player's request window (on logout). */
    public static synchronized void forget(UUID player) {
        REQUESTS.remove(player);
    }

    /** Drops every cached snapshot (on server stop and reload). */
    public static synchronized void clear() {
        CACHE.clear();
    }

    /** The snapshot of the machine that owns {@code pos}: its own block, a structure it is part of, or a controller's structure. */
    public static Optional<HudInspectionSnapshot> snapshot(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity host) {
            boolean formed = !(host instanceof MultiblockHostBlockEntity multi) || multi.isFormed();
            return host.instance().map(i -> build(i, formed, false));
        }
        Optional<StructureMachine> structure = StructureMachines.of(level).covering(pos.asLong());
        if (structure.isPresent()) {
            return structure.get().instance().map(i -> build(i, true, true));
        }
        // a hatch exposes its storages to Jade like a machine's own block does: treat it the same way, so nothing shows twice
        boolean hatch = level.getBlockState(pos).getBlock() instanceof dev.affonso.foundryapparatus.mod.block.AuxiliaryBlock auxiliary
                && auxiliary.hatch().isPresent();
        Optional<HudInspectionSnapshot> found = Optional.empty();
        List<dev.affonso.foundryapparatus.core.api.Identifier> owners = new ArrayList<>();
        for (long owner : new java.util.TreeSet<>(MultiblockWorlds.of(level).index().ownersAt(pos.asLong()))) {
            if (level.isLoaded(BlockPos.of(owner)) && level.getBlockEntity(BlockPos.of(owner)) instanceof MultiblockHostBlockEntity host
                    && host.instance().isPresent()) {
                owners.add(host.instance().get().definition().id());
                if (found.isEmpty()) {
                    found = host.instance().map(i -> build(i, host.isFormed(), !hatch));
                }
            }
        }
        return found.map(s -> HudSnapshotBuilder.withSharedWith(s, owners));
    }

    /**
     * @param allStorages whether to list every storage: HUD mods read items, fluids and energy themselves from a machine's
     *     own block, but not from a structure's other blocks, and never addon types
     */
    static HudInspectionSnapshot build(ApparatusInstance i, boolean formed, boolean allStorages) {
        var rules = i.definition().inspection();
        // on the machine's own block, an author's storage list replaces the HUD mod's own item/fluid/energy lines, so
        // every kind is listed; on another block of a structure those lines are that block's own contents and stay
        boolean ownBlock = !allStorages;
        allStorages = allStorages || rules.replacesHostStorages();
        List<Resource> storages = new ArrayList<>();
        for (ResourceStorage storage : i.storages().values()) {
            resource(storage, allStorages).ifPresent(storages::add);
        }
        Map<String, String> values = new HashMap<>();
        java.util.Set<String> wanted = new java.util.HashSet<>(rules.variables().orElse(List.of()));
        rules.lines().forEach(l -> wanted.addAll(l.with()));
        for (VariableDefinition d : i.definition().variables()) {
            if (d.hudVisible() || wanted.contains(d.name())) {
                MenuState.Variable v = RuntimeMenu.variable(d, i.variables().value(d.name()).orElse(null));
                values.put(d.name(), v.unit().isEmpty() ? v.text() : v.text() + " " + v.unit());
            }
        }
        int progress = i.activeRecipe().map(a -> a.elapsed()).orElse(0);
        int total = i.activeRecipe().map(a -> a.duration()).orElse(0);
        String state = i.isReadOnlyProtected() ? "PROTECTED" : i.state().name();
        HudInspectionSnapshot s = HudSnapshotBuilder.build(i.definition().id(), formed, state, i.reasonCode().name(), progress, total,
                storages, i.definition().variables(), values, rules);
        return ownBlock ? s : s.withParts(new HudInspectionSnapshot.Parts(s.parts().state(), s.parts().reason(), s.parts().progress(), false,
                s.parts().sharedWalls()));
    }

    private static Optional<Resource> resource(ResourceStorage storage, boolean all) {
        String id = storage.storageId();
        return switch (storage) {
            case ExtensionResourceStorage addon -> Optional.of(new Resource(id, addon.resourceTypeId(), addon.substance(), addon.amount(),
                    addon.capacity(), dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.extensions().resourceTypes()
                            .find(addon.resourceTypeId()).map(d -> d.authoringUnit()).orElse("")));
            case XpResourceStorage xp -> Optional.of(new Resource(id, ResourceTypeDescriptor.XP, Optional.empty(), xp.points(), xp.capacity(), "xp"));
            case FluidResourceStorage fluid when all -> Optional.of(new Resource(id, ResourceTypeDescriptor.FLUID, fluid.fluid().map(f -> f.id()),
                    fluid.droplets() / FluidUnits.DROPLETS_PER_MB, fluid.capacityDroplets() / FluidUnits.DROPLETS_PER_MB, "mB"));
            case EnergyResourceStorage energy when all -> Optional.of(new Resource(id, ResourceTypeDescriptor.ENERGY, Optional.empty(),
                    energy.stored(), energy.capacity(), "FE"));
            case ItemResourceStorage items when all -> Optional.of(new Resource(id, ResourceTypeDescriptor.ITEM, Optional.empty(),
                    items.totalCount(), items.capacity(), ""));
            default -> Optional.empty();
        };
    }
}
