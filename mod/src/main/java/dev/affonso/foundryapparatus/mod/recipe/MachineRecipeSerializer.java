package dev.affonso.foundryapparatus.mod.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import io.netty.buffer.ByteBuf;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.crafting.RecipeSerializer;

/**
 * Serializer of {@code foundry_apparatus:machine_recipe}. The codec hands the whole document to the Foundry validator,
 * so a datapack recipe follows exactly the rules of a pack-folder recipe (every v1 field, {@code FA-*} diagnostics with
 * its origin); invalid documents are refused like any malformed recipe. Clients receive the canonical JSON.
 */
public final class MachineRecipeSerializer implements RecipeSerializer<FoundryMachineRecipe> {

    /** NeoForge evaluates load conditions before decoding; the key itself is not part of the Foundry document. */
    private static final String LOADER_CONDITIONS = "neoforge:conditions";
    /**
     * KubeJS adds this field to every recipe a script creates or changes (spec 004 T021/T022): it is not part of the
     * Foundry document, and it is how a recipe is attributed to KubeJS.
     */
    static final String KUBEJS_MARKER = "_kubejs_changed_marker";
    /** The script line a typed KubeJS recipe came from ({@code FoundryKubeRecipe}); read for the report, never kept. */
    public static final String SCRIPT_KEY = "_foundry_script";
    private static final int MAX_JSON_CHARS = 1 << 20;

    private static final MapCodec<FoundryMachineRecipe> CODEC = new MapCodec<>() {
        @Override
        public <T> Stream<T> keys(DynamicOps<T> ops) {
            return Stream.empty();
        }

        @Override
        public <T> DataResult<FoundryMachineRecipe> decode(DynamicOps<T> ops, MapLike<T> input) {
            JsonObject json = new JsonObject();
            boolean[] fromKubeJS = {false};
            String[] script = {null};
            input.entries().forEach(entry -> {
                String key = ops.getStringValue(entry.getFirst()).result().orElse(null);
                if (KUBEJS_MARKER.equals(key)) {
                    fromKubeJS[0] = true;
                } else if (SCRIPT_KEY.equals(key)) {
                    script[0] = ops.getStringValue(entry.getSecond()).result().orElse(null);
                } else if (key != null && !key.equals(LOADER_CONDITIONS)) {
                    json.add(key, ops.convertTo(JsonOps.INSTANCE, entry.getSecond()));
                }
            });
            if (!json.has("type")) { // CraftTweaker's JSON recipes reach this codec without the dispatch key
                json.addProperty("type", "foundry_apparatus:machine_recipe");
            }
            RecipeSourceOrigin origin = fromKubeJS[0] ? RecipeSourceOrigin.KUBEJS
                    : calledByCraftTweaker() ? RecipeSourceOrigin.CRAFTTWEAKER : RecipeSourceOrigin.DATAPACK;
            return origin == RecipeSourceOrigin.DATAPACK ? RuntimeSnapshotHolder.decodeMachineRecipe(json.toString())
                    : RuntimeSnapshotHolder.decodeMachineRecipe(json.toString(), origin, Optional.ofNullable(script[0]));
        }

        @Override
        public <T> RecordBuilder<T> encode(FoundryMachineRecipe recipe, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            for (Map.Entry<String, JsonElement> entry : JsonParser.parseString(recipe.json()).getAsJsonObject().entrySet()) {
                if (!entry.getKey().equals("type")) {
                    prefix.add(entry.getKey(), JsonOps.INSTANCE.convertTo(ops, entry.getValue()));
                }
            }
            return prefix;
        }
    };

    /** Whether a CraftTweaker script is decoding this recipe (its JSON recipes carry no marker of their own). */
    static boolean calledByCraftTweaker() {
        return CRAFTTWEAKER_LOADED.get() && StackWalker.getInstance().walk(frames -> frames
                .anyMatch(f -> f.getClassName().startsWith("com.blamejared.crafttweaker.")));
    }

    private static final java.util.function.Supplier<Boolean> CRAFTTWEAKER_LOADED = com.google.common.base.Suppliers.memoize(
            () -> net.neoforged.fml.ModList.get() != null && net.neoforged.fml.ModList.get().isLoaded("crafttweaker"));

    private static final StreamCodec<ByteBuf, String> JSON = ByteBufCodecs.stringUtf8(MAX_JSON_CHARS);

    /** Canonical JSON + origin; a client that cannot decode it keeps an empty model instead of failing the sync. */
    private static final StreamCodec<RegistryFriendlyByteBuf, FoundryMachineRecipe> STREAM_CODEC = StreamCodec.of(
            (buf, recipe) -> {
                JSON.encode(buf, recipe.json());
                buf.writeEnum(recipe.origin());
            },
            buf -> {
                String json = JSON.decode(buf);
                RecipeSourceOrigin origin = buf.readEnum(RecipeSourceOrigin.class);
                return RuntimeSnapshotHolder.decodeSyncedMachineRecipe(json).result()
                        .map(r -> new FoundryMachineRecipe(r.model(), json, r.declaredId(), origin))
                        .orElseGet(() -> new FoundryMachineRecipe(java.util.Optional.empty(), json, java.util.Optional.empty(), origin));
            });

    @Override
    public MapCodec<FoundryMachineRecipe> codec() {
        return CODEC;
    }

    @Override
    public StreamCodec<RegistryFriendlyByteBuf, FoundryMachineRecipe> streamCodec() {
        return STREAM_CODEC;
    }
}
