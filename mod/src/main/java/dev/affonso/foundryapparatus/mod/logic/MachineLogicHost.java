package dev.affonso.foundryapparatus.mod.logic;

import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.runtime.logic.LogicRuntime;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

/**
 * Where a machine's logic sees the world from: its anchor block, the rotation its offsets turn with (the contract's
 * {@code RelPos} is relative to the machine's facing), the environment (read at most once per tick) and block reads that
 * never load a chunk.
 */
public final class MachineLogicHost implements LogicRuntime.Host {

    /** Turns a machine-local offset into a world delta. */
    @FunctionalInterface
    public interface Rotation {
        int[] apply(int dx, int dy, int dz);

        /** The same turn for a fractional vector (rotations are linear, so it follows from the unit axes). */
        default double[] apply(double dx, double dy, double dz) {
            int[] x = apply(1, 0, 0);
            int[] y = apply(0, 1, 0);
            int[] z = apply(0, 0, 1);
            return new double[] {x[0] * dx + y[0] * dy + z[0] * dz, x[1] * dx + y[1] * dy + z[1] * dz, x[2] * dx + y[2] * dy + z[2] * dz};
        }

        Rotation NONE = (x, y, z) -> new int[] {x, y, z};
    }

    private final Supplier<Level> level;
    private final Supplier<BlockPos> anchor;
    private final Supplier<Rotation> rotation;
    private final Supplier<Boolean> spatial;
    private final WorldActionPort world;
    private boolean ownBlock;
    private EnvironmentSnapshot environment;
    private long environmentTick = Long.MIN_VALUE;

    public MachineLogicHost(Supplier<Level> level, Supplier<BlockPos> anchor, Supplier<Rotation> rotation, Supplier<Boolean> spatial) {
        this(level, anchor, rotation, spatial, pos -> false);
    }

    /** {@code ownCells}: the machine's own positions beyond its block entity (a controller-less structure's blocks). */
    public MachineLogicHost(Supplier<Level> level, Supplier<BlockPos> anchor, Supplier<Rotation> rotation, Supplier<Boolean> spatial,
            java.util.function.LongPredicate ownCells) {
        this.level = level;
        this.anchor = anchor;
        this.rotation = rotation;
        this.spatial = spatial;
        this.world = new MinecraftWorldActionPort(level, rotation, ownCells);
    }

    /** Offsets of a block machine turn with its front (north is the unrotated frame, like vanilla). */
    public static Rotation facing(Direction front) {
        return switch (front) {
            case NORTH -> Rotation.NONE;
            case SOUTH -> (x, y, z) -> new int[] {-x, y, -z};
            case EAST -> (x, y, z) -> new int[] {-z, y, x};
            case WEST -> (x, y, z) -> new int[] {z, y, -x};
            case UP -> (x, y, z) -> new int[] {x, -z, y};
            case DOWN -> (x, y, z) -> new int[] {x, z, -y};
        };
    }

    /** Offsets of a structure turn with the orientation it was built in (row-major orientation matrix). */
    public static Rotation matrix(List<Integer> m) {
        return (x, y, z) -> new int[] {
                m.get(0) * x + m.get(1) * y + m.get(2) * z,
                m.get(3) * x + m.get(4) * y + m.get(5) * z,
                m.get(6) * x + m.get(7) * y + m.get(8) * z};
    }

    @Nullable
    Level level() {
        return level.get();
    }

    /** Where the machine is now (null while it has no place, as an item machine in a chest). */
    @Nullable
    BlockPos anchor() {
        return spatialAvailable() ? anchor.get() : null;
    }

    static boolean blockIs(BlockState state, JsonValue matcher) {
        return matches(state, matcher) == Tri.TRUE;
    }

    /** Most items one check looks at (a pile of thousands costs no more). */
    static final int MAX_ITEMS_CHECKED = 256;

    @Override
    public java.util.List<Integer> itemsInArea(long center, int radius, @Nullable JsonValue item, @Nullable JsonValue fluid) {
        if (!(level() instanceof net.minecraft.server.level.ServerLevel l) || !l.isLoaded(BlockPos.of(center))) {
            return java.util.List.of();
        }
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.item.ItemEntity e : l.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(BlockPos.of(center)).inflate(radius), net.minecraft.world.entity.Entity::isAlive)) {
            if (ids.size() >= MAX_ITEMS_CHECKED) {
                break;
            }
            if ((item == null || LogicServer.itemMatches(e.getItem(), item)) && (fluid == null || fluidIs(e.level().getFluidState(e.blockPosition()), fluid))) {
                ids.add(e.getId());
            }
        }
        return ids;
    }

    /** A {@code FluidMatcher}: a fluid id or {@code #tag} (flowing water counts as water). */
    private static boolean fluidIs(net.minecraft.world.level.material.FluidState state, JsonValue matcher) {
        if (state.isEmpty()) {
            return false;
        }
        String ref = matcher instanceof JsonString s ? s.value()
                : matcher instanceof JsonObject o ? o.get("tag").map(t -> t instanceof JsonString ts ? "#" + ts.value() : null)
                        .orElseGet(() -> o.get("fluid").orElse(null) instanceof JsonString fs ? fs.value() : null) : null;
        if (ref == null) {
            return false;
        }
        if (ref.startsWith("#")) {
            var tag = net.minecraft.resources.ResourceLocation.tryParse(ref.substring(1));
            return tag != null && state.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.FLUID, tag));
        }
        var id = net.minecraft.resources.ResourceLocation.tryParse(ref.contains(":") ? ref : "minecraft:" + ref);
        if (id == null) {
            return false;
        }
        var wanted = net.minecraft.core.registries.BuiltInRegistries.FLUID.get(id);
        return state.getType().isSame(wanted);
    }

    /** The machine is a block of its own (block machines, controllers): it can emit redstone and light. */
    public MachineLogicHost withOwnBlock() {
        this.ownBlock = true;
        return this;
    }

    @Override
    public int countEntities(long center, int radius, @Nullable dev.affonso.foundryapparatus.core.json.JsonValue matcher) {
        if (!(level() instanceof net.minecraft.server.level.ServerLevel l) || !l.isLoaded(BlockPos.of(center))) {
            return 0;
        }
        String wanted = matcher instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString str ? str.value()
                : matcher instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject o
                        ? o.get("tag").map(t -> t instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString ts ? "#" + ts.value() : null)
                                .orElseGet(() -> o.get("entity").orElse(null) instanceof dev.affonso.foundryapparatus.core.json.JsonValue.JsonString es
                                        ? es.value() : null)
                        : null;
        // getEntitiesOfClass only looks at loaded entity sections: it never loads a chunk
        return l.getEntitiesOfClass(net.minecraft.world.entity.Entity.class, new net.minecraft.world.phys.AABB(BlockPos.of(center)).inflate(radius),
                e -> e.isAlive() && !e.isSpectator() && (wanted == null || entityIs(e, wanted))).size();
    }

    private static boolean entityIs(net.minecraft.world.entity.Entity e, String wanted) {
        if (wanted.startsWith("#")) {
            var tag = net.minecraft.resources.ResourceLocation.tryParse(wanted.substring(1));
            return tag != null && e.getType().is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ENTITY_TYPE, tag));
        }
        var id = net.minecraft.resources.ResourceLocation.tryParse(wanted.contains(":") ? wanted : "minecraft:" + wanted);
        return id != null && net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).equals(id);
    }

    @Override
    public boolean hasOwnBlock() {
        return ownBlock;
    }

    @Override
    public long anchorPos() {
        BlockPos pos = anchor.get();
        return pos == null ? 0 : pos.asLong();
    }

    @Override
    public long offset(int dx, int dy, int dz) {
        BlockPos pos = anchor.get();
        return pos == null ? 0 : offsetFrom(pos.asLong(), dx, dy, dz);
    }

    /** From a trigger's target, offsets turn with the machine, as they do from the machine itself. */
    @Override
    public long offsetFrom(long base, int dx, int dy, int dz) {
        int[] d = rotation.get().apply(dx, dy, dz);
        return BlockPos.of(base).offset(d[0], d[1], d[2]).asLong();
    }

    @Override
    public EnvironmentSnapshot environment() {
        Level l = level();
        BlockPos pos = anchor.get();
        if (l == null || pos == null) {
            return EnvironmentSnapshot.NONE;
        }
        if (environment == null || environmentTick != l.getGameTime()) {
            environmentTick = l.getGameTime();
            var biome = l.getBiome(pos).unwrapKey().map(k -> LogicServer.id(k.location())).orElse(EnvironmentSnapshot.NONE.biome());
            environment = new EnvironmentSnapshot(biome, LogicServer.id(l.dimension().location()), l.isRaining(), l.isThundering(),
                    l.getDayTime(), l.getBrightness(LightLayer.SKY, pos), l.getBrightness(LightLayer.BLOCK, pos), l.getBestNeighborSignal(pos));
        }
        return environment;
    }

    @Override
    public WorldActionPort world() {
        return world;
    }

    @Override
    public boolean spatialAvailable() {
        return level() != null && anchor.get() != null && spatial.get();
    }

    @Override
    public Tri blockMatches(long packed, JsonValue matcher) {
        Level l = level();
        BlockPos pos = BlockPos.of(packed);
        if (l == null || !l.isLoaded(pos)) {
            return Tri.UNKNOWN;
        }
        return matches(l.getBlockState(pos), matcher);
    }

    /** A {@code BlockMatcher}: {@code "id"}, {@code "#tag"}, or {@code {"block"|"tag", "properties"}}. */
    static Tri matches(BlockState state, JsonValue matcher) {
        String ref;
        JsonObject properties = null;
        if (matcher instanceof JsonString s) {
            ref = s.value();
        } else if (matcher instanceof JsonObject o) {
            if (o.get("block").orElse(null) instanceof JsonString b) {
                ref = b.value();
            } else if (o.get("tag").orElse(null) instanceof JsonString t) {
                ref = t.value().startsWith("#") ? t.value() : "#" + t.value();
            } else {
                ref = null;
            }
            properties = o.get("properties").orElse(null) instanceof JsonObject p ? p : null;
        } else {
            return Tri.UNKNOWN;
        }
        if (ref == null) {
            return Tri.UNKNOWN;
        }
        boolean kind;
        if (ref.startsWith("#")) {
            ResourceLocation tag = ResourceLocation.tryParse(ref.substring(1));
            if (tag == null) {
                return Tri.UNKNOWN;
            }
            kind = state.is(TagKey.create(Registries.BLOCK, tag));
        } else {
            ResourceLocation id = ResourceLocation.tryParse(ref.contains(":") ? ref : "minecraft:" + ref);
            if (id == null) {
                return Tri.UNKNOWN;
            }
            kind = BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(id);
        }
        if (!kind || properties == null) {
            return kind ? Tri.TRUE : Tri.FALSE;
        }
        for (var e : properties.members().entrySet()) {
            Property<?> property = state.getBlock().getStateDefinition().getProperty(e.getKey());
            JsonValue v = e.getValue().value();
            String wanted = v instanceof JsonString s ? s.value()
                    : v instanceof JsonValue.JsonBoolean bool ? String.valueOf(bool.value())
                    : v instanceof JsonValue.JsonNumber n ? Long.toString((long) n.doubleValue()) : "";
            if (property == null || !name(state, property).equals(wanted)) {
                return Tri.FALSE;
            }
        }
        return Tri.TRUE;
    }

    private static <T extends Comparable<T>> String name(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }
}
