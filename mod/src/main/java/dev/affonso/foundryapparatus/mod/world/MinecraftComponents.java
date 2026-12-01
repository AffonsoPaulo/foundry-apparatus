package dev.affonso.foundryapparatus.mod.world;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.runtime.port.ComponentMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.ResourceResolver;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentPredicate;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Data components with the game's own codecs and the same semantics as NeoForge's component ingredient: partial match
 * by default (listed components present with equal values, others ignored), exact match when {@code strict}. Output
 * patches are applied like vanilla recipe results ({@code "!id"} removes a default). Decoded values are cached per JSON.
 *
 * <p>Fluid components need the loader's fluid stack and are phase-gated ({@code fluid_components}): until activated they
 * are accepted and ignored, so fluid matching only checks id or tag.
 */
public final class MinecraftComponents implements ComponentMatcher, ResourceResolver {

    private final HolderLookup.Provider registries;
    private final Map<String, DataResult<DataComponentPredicate>> predicates = new ConcurrentHashMap<>();
    private final Map<String, DataResult<DataComponentPatch>> patches = new ConcurrentHashMap<>();

    public MinecraftComponents(HolderLookup.Provider registries) {
        this.registries = registries;
    }

    private RegistryOps<JsonElement> ops() {
        return registries.createSerializationContext(JsonOps.INSTANCE);
    }

    /** Decodes a predicate JSON; the error message describes an invalid component id or value. */
    public DataResult<DataComponentPredicate> predicate(String json) {
        return predicates.computeIfAbsent(json, j -> DataComponentPredicate.CODEC.parse(ops(), JsonParser.parseString(j)));
    }

    /** Decodes a patch JSON ({@code "!id"} removals allowed). */
    public DataResult<DataComponentPatch> patch(String json) {
        return patches.computeIfAbsent(json, j -> DataComponentPatch.CODEC.parse(ops(), JsonParser.parseString(j)));
    }

    /** Validation helper: the decode error of a spec, if any (used for FA-REF-005). */
    public Optional<String> error(ComponentSpec spec, boolean output) {
        if (spec.isEmpty()) {
            return Optional.empty();
        }
        DataResult<?> result = output ? patch(spec.json()) : predicate(spec.json());
        return result.error().map(e -> e.message());
    }

    @Override
    public boolean matches(ItemVariant variant, ComponentSpec spec) {
        if (spec.isEmpty()) {
            return true;
        }
        Optional<DataComponentPredicate> predicate = predicate(spec.json()).result();
        if (predicate.isEmpty()) {
            return false; // invalid declaration: reported by FA-REF-005, never matches
        }
        ItemStack stack = MinecraftVariants.toStack(variant, 1, registries);
        if (!spec.strict()) {
            return predicate.get().test(stack);
        }
        ItemStack expected = new ItemStack(stack.getItem());
        expected.applyComponents(predicate.get().asPatch());
        return ItemStack.isSameItemSameComponents(stack, expected);
    }

    @Override
    public boolean matches(FluidVariant variant, ComponentSpec spec) {
        return true; // fluid_components is phase-gated: accepted and ignored until the loader bridge exists
    }

    @Override
    public Optional<ItemVariant> item(Identifier id, String componentsPatch) {
        return BuiltInRegistries.ITEM.getOptional(MinecraftVariants.location(id)).filter(i -> i != Items.AIR).flatMap(item -> {
            ItemStack stack = new ItemStack(item);
            if (!componentsPatch.isEmpty()) {
                Optional<DataComponentPatch> patch = patch(componentsPatch).result();
                if (patch.isEmpty()) {
                    return Optional.empty(); // invalid patch: reported by FA-REF-005, the output cannot be produced
                }
                stack.applyComponents(patch.get());
            }
            return Optional.of(MinecraftVariants.toVariant(stack, registries));
        });
    }

    @Override
    public Optional<FluidVariant> fluid(Identifier id, String componentsPatch) {
        return MinecraftTagLookup.INSTANCE.fluid(id);
    }
}
