package dev.affonso.foundryapparatus.mod.logic;

import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonArray;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonBoolean;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonNumber;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonString;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort;
import dev.affonso.foundryapparatus.core.runtime.variables.ConditionEvaluator.Tri;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Machine logic's access to the world (spec 003 T005). Every change:
 * <ul>
 *   <li>never loads a chunk (an unloaded target is skipped) and stays inside the world's height and border;</li>
 *   <li>acts as the machine's owner: a fake player with the owner's id goes through the game's break and place events,
 *       so protection mods and spawn protection decide; a machine without an owner changes nothing in the world;</li>
 *   <li>never breaks or replaces a block that cannot be broken ({@code destroySpeed < 0}) or that holds a block entity
 *       (containers, machines, the machine itself);</li>
 *   <li>never harms Creative or Spectator players.</li>
 * </ul>
 */
final class MinecraftWorldActionPort implements WorldActionPort {

    private final Supplier<Level> level;
    private final Supplier<MachineLogicHost.Rotation> rotation;
    private final java.util.function.LongPredicate ownCells;

    MinecraftWorldActionPort(Supplier<Level> level, Supplier<MachineLogicHost.Rotation> rotation, java.util.function.LongPredicate ownCells) {
        this.level = level;
        this.rotation = rotation;
        this.ownCells = ownCells;
    }

    private Optional<ServerLevel> server() {
        return level.get() instanceof ServerLevel s ? Optional.of(s) : Optional.empty();
    }

    private static ServerPlayer actor(ServerLevel level, UUID owner) {
        return PlatformServices.get().actingPlayer(level, owner);
    }

    /** Loaded, inside the build height and the world border. */
    private static boolean reachable(ServerLevel level, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.getWorldBorder().isWithinBounds(pos) && level.isLoaded(pos);
    }

    @Override
    public WorldActionOutcome canModifyBlock(long packedPos, Optional<UUID> owner) {
        Optional<ServerLevel> l = server();
        BlockPos pos = BlockPos.of(packedPos);
        if (l.isEmpty() || !reachable(l.get(), pos)) {
            return WorldActionOutcome.DENIED_UNLOADED;
        }
        if (owner.isEmpty()) {
            return WorldActionOutcome.DENIED_NO_OWNER;
        }
        ServerPlayer actor = actor(l.get(), owner.get());
        return l.get().mayInteract(actor, pos) ? WorldActionOutcome.ALLOWED : WorldActionOutcome.DENIED_PROTECTED;
    }

    @Override
    public WorldActionOutcome mutateBlock(long packedPos, BlockMutationSpec spec, Optional<UUID> owner) {
        WorldActionOutcome can = canModifyBlock(packedPos, owner);
        if (can != WorldActionOutcome.ALLOWED) {
            return can;
        }
        if (ownCells.test(packedPos)) {
            return WorldActionOutcome.DENIED_INDESTRUCTIBLE; // the machine never takes itself apart
        }
        ServerLevel l = server().orElseThrow();
        BlockPos pos = BlockPos.of(packedPos);
        ServerPlayer actor = actor(l, owner.orElseThrow());
        BlockState current = l.getBlockState(pos);
        JsonObject p = spec.params();
        return switch (spec.action().path()) {
            case "break_block" -> {
                if (current.isAir()) {
                    yield WorldActionOutcome.ALLOWED;
                }
                WorldActionOutcome breakable = breakable(l, pos, current, actor);
                if (breakable != WorldActionOutcome.ALLOWED) {
                    yield breakable;
                }
                l.destroyBlock(pos, bool(p, "drop", true), actor);
                yield WorldActionOutcome.ALLOWED;
            }
            case "place_block" -> {
                boolean replaceable = "replaceable".equals(str(p, "replace"));
                if (!(current.isAir() || replaceable && current.canBeReplaced()) || l.getBlockEntity(pos) != null) {
                    yield WorldActionOutcome.ALLOWED; // occupied: nothing to do
                }
                Optional<BlockState> state = state(p.get("block").orElse(null));
                yield state.isEmpty() ? WorldActionOutcome.DENIED_PROTECTED : place(l, pos, state.get(), actor);
            }
            case "transform_block" -> {
                JsonValue from = p.get("from").orElse(null);
                if (from == null || MachineLogicHost.matches(current, from) != Tri.TRUE) {
                    yield WorldActionOutcome.ALLOWED; // a different block: nothing to transform
                }
                Optional<BlockState> to = state(p.get("to").orElse(null));
                if (to.isEmpty()) {
                    yield WorldActionOutcome.DENIED_PROTECTED;
                }
                WorldActionOutcome breakable = breakable(l, pos, current, actor);
                yield breakable != WorldActionOutcome.ALLOWED ? breakable : place(l, pos, to.get(), actor);
            }
            default -> WorldActionOutcome.DENIED_PROTECTED;
        };
    }

    /** Whether the owner may break the block here (indestructible and block-entity blocks never). */
    private static WorldActionOutcome breakable(ServerLevel l, BlockPos pos, BlockState state, ServerPlayer actor) {
        if (state.getDestroySpeed(l, pos) < 0 || l.getBlockEntity(pos) != null) {
            return WorldActionOutcome.DENIED_INDESTRUCTIBLE;
        }
        return PlatformServices.get().mayBreak(l, actor, pos, state) ? WorldActionOutcome.ALLOWED : WorldActionOutcome.DENIED_PROTECTED;
    }

    /** Places as the owner: the change is undone if a protection mod cancels the place event. */
    private static WorldActionOutcome place(ServerLevel l, BlockPos pos, BlockState state, ServerPlayer actor) {
        boolean cancelledAfter = !PlatformServices.get().placeAs(l, actor, pos, state) && !l.getBlockState(pos).equals(state);
        return cancelledAfter ? WorldActionOutcome.DENIED_PROTECTED : WorldActionOutcome.ALLOWED;
    }

    @Override
    public int countEntitiesInBox(long anchorPos, int radius) {
        return server().map(l -> l.getEntitiesOfClass(Entity.class, box(anchorPos, radius), e -> e.isAlive() && !e.isSpectator()).size())
                .orElse(0);
    }

    private static AABB box(long center, int radius) {
        return new AABB(BlockPos.of(center)).inflate(radius);
    }

    @Override
    public WorldActionOutcome applyEntityAction(long at, int radius, EntityActionSpec spec, Optional<UUID> owner) {
        Optional<ServerLevel> found = server();
        BlockPos pos = BlockPos.of(at);
        if (found.isEmpty() || !reachable(found.get(), pos)) {
            return WorldActionOutcome.DENIED_UNLOADED;
        }
        if (owner.isEmpty()) {
            return WorldActionOutcome.DENIED_NO_OWNER;
        }
        ServerLevel l = found.get();
        ServerPlayer actor = actor(l, owner.get());
        if (!l.mayInteract(actor, pos)) {
            return WorldActionOutcome.DENIED_PROTECTED;
        }
        JsonObject p = spec.params();
        Vec3 center = Vec3.atCenterOf(pos);
        switch (spec.action().path()) {
            case "drop_item" -> {
                JsonObject item = p.get("item").orElse(null) instanceof JsonObject o ? o : null;
                Item kind = item == null ? Items.AIR : lookup(BuiltInRegistries.ITEM, str(item, "item")).orElse(Items.AIR);
                if (kind == Items.AIR) {
                    return WorldActionOutcome.DENIED_PROTECTED;
                }
                int count = Math.max(1, Math.min(64, integer(item, "count", 1)));
                l.addFreshEntity(new ItemEntity(l, center.x, center.y, center.z, new ItemStack(kind, count)));
            }
            case "spawn_entity" -> {
                Optional<EntityType<?>> type = lookup(BuiltInRegistries.ENTITY_TYPE, str(p, "entity"));
                if (type.isEmpty() || !type.get().canSummon() || type.get() == EntityType.PLAYER) {
                    return WorldActionOutcome.DENIED_PROTECTED;
                }
                int count = Math.max(1, Math.min(16, integer(p, "count", 1)));
                for (int i = 0; i < count; i++) {
                    // the game's own spawn path: mobs get their equipment and spawn data like a spawn egg's
                    if (type.get().spawn(l, pos, net.minecraft.world.entity.MobSpawnType.MOB_SUMMONED) == null) {
                        return WorldActionOutcome.DENIED_PROTECTED;
                    }
                }
            }
            case "damage_entities" -> {
                float amount = (float) number(p, "amount", 1);
                // magic damage caused by the owner: kill credit, PvP rules and protection mods all see the owner
                net.minecraft.world.damagesource.DamageSource source = l.damageSources().indirectMagic(actor, actor);
                for (LivingEntity e : targets(l, at, radius, p)) {
                    if (mayAffect(l, actor, e, true)) {
                        e.hurt(source, amount);
                    }
                }
            }
            case "apply_effect" -> {
                Optional<Holder.Reference<MobEffect>> effect = rl(str(p, "effect"))
                        .map(id -> net.minecraft.resources.ResourceKey.create(Registries.MOB_EFFECT, id))
                        .flatMap(BuiltInRegistries.MOB_EFFECT::getHolder);
                if (effect.isEmpty()) {
                    return WorldActionOutcome.DENIED_PROTECTED;
                }
                int duration = Math.max(1, Math.min(72000, integer(p, "duration_ticks", 100)));
                int amplifier = Math.max(0, Math.min(9, integer(p, "amplifier", 0)));
                boolean harmful = effect.get().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL;
                for (LivingEntity e : targets(l, at, radius, p)) {
                    if (mayAffect(l, actor, e, harmful)) {
                        e.addEffect(new MobEffectInstance(effect.get(), duration, amplifier), actor);
                    }
                }
            }
            case "controlled_explosion" -> {
                float power = (float) Math.max(0.5, Math.min(4.0, number(p, "power", 1)));
                int reach = (int) Math.ceil(power * 2) + 1;
                if (!l.hasChunksAt(pos.offset(-reach, -reach, -reach), pos.offset(reach, reach, reach))) {
                    return WorldActionOutcome.DENIED_UNLOADED; // the blast would reach into chunks that are not loaded
                }
                boolean breaks = bool(p, "breaks_blocks", false);
                l.explode(actor, null, new OwnerExplosion(actor), center.x, center.y, center.z, power, false,
                        breaks ? Level.ExplosionInteraction.BLOCK : Level.ExplosionInteraction.NONE);
            }
            default -> {
                return WorldActionOutcome.DENIED_PROTECTED;
            }
        }
        return WorldActionOutcome.ALLOWED;
    }

    /**
     * Blocks a machine's explosion may break: the same rules as {@code break_block} (never unbreakable blocks, block
     * entities, the machine's own cells, or what the owner may not break).
     */
    private final class OwnerExplosion extends net.minecraft.world.level.ExplosionDamageCalculator {
        private final ServerPlayer actor;

        OwnerExplosion(ServerPlayer actor) {
            this.actor = actor;
        }

        @Override
        public boolean shouldBlockExplode(net.minecraft.world.level.Explosion explosion, net.minecraft.world.level.BlockGetter getter,
                BlockPos pos, BlockState state, float power) {
            if (state.isAir() || !(getter instanceof ServerLevel l) || ownCells.test(pos.asLong()) || !l.isLoaded(pos)) {
                return false;
            }
            return super.shouldBlockExplode(explosion, getter, pos, state, power) && l.mayInteract(actor, pos)
                    && breakable(l, pos, state, actor) == WorldActionOutcome.ALLOWED;
        }
    }

    /** Living entities in the area matching {@code entity}, never Creative or Spectator players. */
    /**
     * Whether the owner may affect this entity: the owner may interact where it stands (claims checked per target, not
     * only at the area's center) and, when it hurts, the server's PvP and team rules allow the owner to harm a player.
     */
    static boolean mayAffect(ServerLevel l, ServerPlayer actor, LivingEntity target, boolean hurts) {
        if (!l.mayInteract(actor, target.blockPosition())) {
            return false;
        }
        // asked from the target's side, as the game does when a player takes damage (a fake player always says no for itself)
        return !hurts || !(target instanceof Player player) || player.canHarmPlayer(actor);
    }

    private static java.util.List<LivingEntity> targets(ServerLevel l, long center, int radius, JsonObject p) {
        String matcher = str(p, "entity");
        return l.getEntitiesOfClass(LivingEntity.class, box(center, radius), e -> e.isAlive()
                && !(e instanceof Player player && (player.isCreative() || player.isSpectator()))
                && (matcher == null || entityMatches(e, matcher)));
    }

    private static boolean entityMatches(Entity e, String matcher) {
        if (matcher.startsWith("#")) {
            return rl(matcher.substring(1)).map(t -> e.getType().is(TagKey.create(Registries.ENTITY_TYPE, t))).orElse(false);
        }
        return rl(matcher).map(id -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).equals(id)).orElse(false);
    }

    @Override
    public void emitCosmetic(long anchorPos, EffectEmissionSpec spec) {
        Optional<ServerLevel> found = server();
        BlockPos pos = BlockPos.of(anchorPos);
        if (found.isEmpty() || !found.get().isLoaded(pos)) {
            return;
        }
        ServerLevel l = found.get();
        JsonObject p = spec.params();
        // the offset is measured from the block's corner and turns with the machine around the block's center
        double[] raw = vector(p.get("offset").orElse(null), 0.5, 1.0, 0.5);
        double[] offset = rotation.get().apply(raw[0] - 0.5, raw[1] - 0.5, raw[2] - 0.5);
        // relative to the anchor block's corner: the payload carries the anchor once and small offsets
        float x = (float) (0.5 + offset[0]);
        float y = (float) (0.5 + offset[1]);
        float z = (float) (0.5 + offset[2]);
        switch (spec.action().path()) {
            case "spawn_particles" -> particle(p).ifPresent(options -> {
                double[] rawSpread = vector(p.get("spread").orElse(null), 0.25, 0.25, 0.25);
                double[] turned = rotation.get().apply(rawSpread[0], rawSpread[1], rawSpread[2]);
                int count = Math.max(1, Math.min(64, integer(p, "count", 8)));
                boolean dust = options instanceof DustParticleOptions;
                int color = dust ? color(p) : -1;
                dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.queue(l, pos, dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload.Effect
                        .particles(BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType()).toString(), x, y, z, (float) Math.abs(turned[0]),
                                (float) Math.abs(turned[1]), (float) Math.abs(turned[2]), (float) number(p, "speed", 0.02), count, color,
                                dust ? (float) Math.max(0.01, Math.min(4, number(p, "scale", 1))) : 0));
            });
            // any sound id: registered ones and those a resource pack declares (players' games resolve it by name)
            case "play_sound" -> rl(str(p, "sound")).ifPresent(id -> dev.affonso.foundryapparatus.mod.visual.ApparatusEffects.queue(l, pos,
                    dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload.Effect.sound(id.toString(), x, y, z,
                            (float) Math.max(0, Math.min(4, number(p, "volume", 1))), (float) Math.max(0.5, Math.min(2, number(p, "pitch", 1))),
                            l.getRandom().nextLong())));
            default -> {
                // play_animation: the machine's animated parts with an event drive of that name play it (spec 003 US5)
                if (l.getBlockEntity(pos) instanceof dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity host) {
                    host.queueAnimationEvent(str(p, "event"));
                }
            }
        }
    }

    /** A simple particle, or {@code minecraft:dust} with its {@code color} and {@code scale}. */
    private static Optional<ParticleOptions> particle(JsonObject p) {
        Optional<ResourceLocation> id = rl(str(p, "particle"));
        if (id.isEmpty()) {
            return Optional.empty();
        }
        if (id.get().equals(ResourceLocation.withDefaultNamespace("dust"))) {
            int rgb = color(p);
            float scale = (float) Math.max(0.01, Math.min(4, number(p, "scale", 1)));
            return Optional.of(new DustParticleOptions(new Vector3f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f), scale));
        }
        return Optional.ofNullable(BuiltInRegistries.PARTICLE_TYPE.get(id.get())).filter(t -> t instanceof SimpleParticleType)
                .map(t -> (ParticleOptions) t);
    }

    /** A dust particle's {@code color} ({@code #RRGGBB}); red when missing or malformed. */
    private static int color(JsonObject p) {
        String color = str(p, "color");
        return color != null && color.matches("#[0-9a-fA-F]{6}") ? Integer.parseInt(color.substring(1), 16) : 0xFF0000;
    }

    @Override
    public HolderContext resolveHolder(UUID holder, String expectedDimension, UUID itemSessionToken) {
        return HolderContext.INVALID;
    }

    // ------------------------------------------------------------------------------------------ params

    /** {@code {"block": id, "properties"?: {...}}} as a block state; unknown blocks or values: empty. */
    static Optional<BlockState> state(JsonValue spec) {
        if (!(spec instanceof JsonObject o)) {
            return Optional.empty();
        }
        Optional<Block> block = lookup(BuiltInRegistries.BLOCK, str(o, "block"));
        if (block.isEmpty() || block.get() == Blocks.AIR && !"minecraft:air".equals(str(o, "block"))) {
            return Optional.empty();
        }
        BlockState state = block.get().defaultBlockState();
        if (o.get("properties").orElse(null) instanceof JsonObject props) {
            for (var e : props.members().entrySet()) {
                Property<?> property = block.get().getStateDefinition().getProperty(e.getKey());
                JsonValue v = e.getValue().value();
                String value = v instanceof JsonString s ? s.value() : v instanceof JsonBoolean b ? String.valueOf(b.value())
                        : v instanceof JsonNumber n ? Long.toString((long) n.doubleValue()) : null;
                if (property == null || value == null) {
                    return Optional.empty();
                }
                Optional<BlockState> next = with(state, property, value);
                if (next.isEmpty()) {
                    return Optional.empty();
                }
                state = next.get();
            }
        }
        return Optional.of(state);
    }

    private static <T extends Comparable<T>> Optional<BlockState> with(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v));
    }

    private static <T> Optional<T> lookup(net.minecraft.core.Registry<T> registry, String id) {
        return rl(id).filter(registry::containsKey).map(registry::get);
    }

    private static Optional<ResourceLocation> rl(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(ResourceLocation.tryParse(id.contains(":") ? id : "minecraft:" + id));
    }

    private static String str(JsonObject p, String name) {
        return p.get(name).orElse(null) instanceof JsonString s ? s.value() : null;
    }

    private static int integer(JsonObject p, String name, int fallback) {
        return p.get(name).orElse(null) instanceof JsonNumber n ? (int) n.doubleValue() : fallback;
    }

    private static double number(JsonObject p, String name, double fallback) {
        return p.get(name).orElse(null) instanceof JsonNumber n && Double.isFinite(n.doubleValue()) ? n.doubleValue() : fallback;
    }

    private static boolean bool(JsonObject p, String name, boolean fallback) {
        return p.get(name).orElse(null) instanceof JsonBoolean b ? b.value() : fallback;
    }

    /** {@code [x, y, z]} numbers, each kept within 8 blocks; the defaults when absent. */
    private static double[] vector(JsonValue v, double x, double y, double z) {
        double[] out = {x, y, z};
        if (v instanceof JsonArray a && a.elements().size() == 3) {
            for (int i = 0; i < 3; i++) {
                if (a.elements().get(i) instanceof JsonNumber n && Double.isFinite(n.doubleValue())) {
                    out[i] = Math.max(-8, Math.min(8, n.doubleValue()));
                }
            }
        }
        return out;
    }
}
