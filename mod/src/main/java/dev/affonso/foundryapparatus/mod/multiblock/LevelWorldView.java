package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * What multiblock matching sees of a server level. {@link #isChunkLoaded} never loads a chunk, and the matcher always asks
 * it before reading a block. Tags are checked one at a time ({@code state.is(tag)}), not listed.
 */
public final class LevelWorldView implements WorldView {

    private final ServerLevel level;

    public LevelWorldView(ServerLevel level) {
        this.level = level;
    }

    @Override
    public BlockMatchInfo getBlockAt(long packedPos) {
        return info(level, BlockPos.of(packedPos));
    }

    /**
     * What matching sees at {@code pos}, on either side. A controllerless key-block proxy is seen as the original block it
     * shows (with no data): the structure it belongs to still matches its pattern.
     */
    public static BlockMatchInfo info(net.minecraft.world.level.BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
        if (entity instanceof dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity host && host.isProxy() && host.mimic().isPresent()) {
            return of(host.mimic().get(), false);
        }
        // A container holding items, or any other block entity (a sign's text, a spawner...), counts as data.
        boolean data = entity instanceof Container container ? !container.isEmpty() : entity != null;
        return of(state, data);
    }

    private static BlockMatchInfo of(BlockState state, boolean data) {
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return new BlockMatchInfo(Identifier.of(key.getNamespace(), key.getPath()), new Tags(state), properties(state), state.isAir(), data);
    }

    @Override
    public boolean isChunkLoaded(long packedPos) {
        // Only a chunk that is fully loaded counts; never a chunk still loading (reading it would block or deadlock).
        return isFullyLoaded(level, BlockPos.of(packedPos));
    }

    @Override
    public EnvironmentSnapshot getEnvironmentAt(long packedPos) {
        return EnvironmentSnapshot.NONE;
    }

    /** Whether the chunk holding {@code pos} is loaded and FULL, checked without loading or waiting for it. */
    public static boolean isFullyLoaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    private static Map<String, String> properties(BlockState state) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<Property<?>, Comparable<?>> e : state.getValues().entrySet()) {
            out.put(e.getKey().getName(), name(e.getKey(), e.getValue()));
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String name(Property property, Comparable value) {
        return property.getName(value);
    }

    /** A block state's tags, answering {@code contains} directly instead of listing every tag. */
    private static final class Tags extends AbstractSet<Identifier> {
        private final BlockState state;

        Tags(BlockState state) {
            this.state = state;
        }

        @Override
        public boolean contains(Object o) {
            return o instanceof Identifier id
                    && state.is(TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())));
        }

        @Override
        public Iterator<Identifier> iterator() {
            return state.getTags().map(t -> Identifier.of(t.location().getNamespace(), t.location().getPath())).iterator();
        }

        @Override
        public int size() {
            return (int) state.getTags().count();
        }
    }
}
