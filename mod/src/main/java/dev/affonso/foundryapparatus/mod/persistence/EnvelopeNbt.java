package dev.affonso.foundryapparatus.mod.persistence;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.ShortTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * Converts the neutral envelope tree of {@code :core} to NBT and back.
 *
 * <ul>
 *   <li>Known values map to their NBT types ({@code Integer}→Int, {@code Long}→Long, {@code Boolean}→Byte, ...).</li>
 *   <li>Item variants are written with {@link MinecraftVariants#encodeItem} under the {@code variant} key of item payload
 *       entries; fluids as {@code {"id": ...}} under {@code fluid}.</li>
 *   <li>{@code variables} values become {@code Byte} (booleans), {@code Double} or {@code String}; other tags stay opaque.</li>
 *   <li>Unknown top-level keys (and {@code scheduled_actions} entries that are not compounds) are kept as the original NBT tags (opaque to
 *       {@code :core}) and written back unchanged (M3).</li>
 *   <li>NBT lists must be homogeneous; a heterogeneous list is rejected rather than silently converted.</li>
 * </ul>
 */
public final class EnvelopeNbt {

    private static final Set<String> STRUCTURED = Set.of(EnvelopeCodec.ENVELOPE_VERSION, EnvelopeCodec.DATA_VERSION,
            EnvelopeCodec.DEFINITION_ID, EnvelopeCodec.OWNER_UUID, EnvelopeCodec.STORAGES, EnvelopeCodec.ACTIVE_RECIPE,
            EnvelopeCodec.PRESERVED_STORAGES, EnvelopeCodec.LOGIC_OUTPUTS);

    private EnvelopeNbt() {
    }

    // ------------------------------------------------------------------------------------------ tree → NBT

    public static CompoundTag encode(Map<String, Object> tree, HolderLookup.Provider registries) {
        return (CompoundTag) toTag(tree, registries);
    }

    private static Tag toTag(Object value, HolderLookup.Provider registries) {
        return switch (value) {
            case Tag tag -> tag.copy();
            case String s -> StringTag.valueOf(s);
            case Integer i -> IntTag.valueOf(i);
            case Long l -> LongTag.valueOf(l);
            case Double d -> DoubleTag.valueOf(d);
            case Float f -> FloatTag.valueOf(f);
            case Boolean b -> ByteTag.valueOf(b);
            case Byte b -> ByteTag.valueOf(b);
            case Short sh -> ShortTag.valueOf(sh);
            case ItemVariant v -> MinecraftVariants.encodeItem(v, registries);
            case FluidVariant f -> {
                CompoundTag t = new CompoundTag();
                t.putString("id", f.id().toString());
                yield t;
            }
            case Map<?, ?> map -> {
                CompoundTag compound = new CompoundTag();
                map.forEach((k, v) -> compound.put(String.valueOf(k), toTag(v, registries)));
                yield compound;
            }
            case List<?> list -> {
                ListTag tagList = new ListTag();
                for (Object element : list) {
                    boolean added;
                    try {
                        added = tagList.add(toTag(element, registries));
                    } catch (UnsupportedOperationException e) {
                        added = false; // 1.21 ListTag throws on a type mismatch
                    }
                    if (!added) {
                        throw new IllegalArgumentException("NBT lists must be homogeneous: " + list);
                    }
                }
                yield tagList;
            }
            default -> throw new IllegalArgumentException("Unsupported envelope value: " + value.getClass().getName());
        };
    }

    // ------------------------------------------------------------------------------------------ NBT → tree

    /**
     * A saved variable value as {@code :core} reads it: a byte stays a {@code Byte} (that is how a boolean is stored),
     * other numbers become {@code Double}, text a {@code String}; anything else is kept as the NBT tag and written back
     * unchanged.
     */
    private static Object variableValue(Tag tag) {
        return switch (tag) {
            case ByteTag b -> b.getAsByte();
            case net.minecraft.nbt.NumericTag n -> n.getAsDouble();
            case StringTag str -> str.getAsString();
            default -> tag.copy();
        };
    }

    public static Map<String, Object> decode(CompoundTag tag, HolderLookup.Provider registries) {
        Map<String, Object> tree = new LinkedHashMap<>();
        for (String key : tag.getAllKeys()) {
            Tag value = tag.get(key);
            if (key.equals(EnvelopeCodec.VARIABLES) && value instanceof CompoundTag vars) {
                Map<String, Object> values = new LinkedHashMap<>();
                vars.getAllKeys().forEach(k -> values.put(k, variableValue(vars.get(k))));
                tree.put(key, values);
            } else if (key.equals(EnvelopeCodec.SCHEDULED_ACTIONS) && value instanceof ListTag list) {
                // typed entries (step_id, remaining_ticks, depth, anchor) for :core's ScheduledActionQueue; anything else
                // stays the original tag and is written back unchanged
                List<Object> entries = new ArrayList<>();
                list.forEach(t -> entries.add(t instanceof CompoundTag ? fromTag(t) : t.copy()));
                tree.put(key, entries);
            } else if (STRUCTURED.contains(key)) {
                tree.put(key, fromTag(value));
            } else {
                tree.put(key, value.copy()); // unknown key: opaque, written back verbatim
            }
        }
        if (tree.get(EnvelopeCodec.STORAGES) instanceof Map<?, ?> storages) {
            storages.values().forEach(payload -> resolveVariants(payload, registries));
        }
        if (tree.get(EnvelopeCodec.PRESERVED_STORAGES) instanceof Map<?, ?> preserved) {
            preserved.values().forEach(entry -> {
                if (entry instanceof Map<?, ?> e) {
                    resolveVariants(e.get("payload"), registries);
                }
            });
        }
        return tree;
    }

    private static Object fromTag(Tag tag) {
        return switch (tag) {
            case CompoundTag compound -> {
                Map<String, Object> map = new LinkedHashMap<>();
                for (String key : compound.getAllKeys()) {
                    map.put(key, fromTag(compound.get(key)));
                }
                yield map;
            }
            case ListTag list -> {
                List<Object> out = new ArrayList<>();
                list.forEach(t -> out.add(fromTag(t)));
                yield out;
            }
            case StringTag s -> s.getAsString();
            case IntTag i -> i.getAsInt();
            case LongTag l -> l.getAsLong();
            case DoubleTag d -> d.getAsDouble();
            case FloatTag f -> f.getAsFloat();
            case NumericTag n -> n.getAsNumber();
            default -> tag.copy();
        };
    }

    /**
     * Replaces the {@code variant} compounds of an item payload (its {@code slots} and {@code items} lists) by item variants and the {@code fluid} compound of a fluid
     * payload by a fluid variant (in place). Items that no longer exist stay as raw NBT, so nothing is lost.
     */
    @SuppressWarnings("unchecked")
    private static void resolveVariants(Object payload, HolderLookup.Provider registries) {
        if (!(payload instanceof Map<?, ?> raw)) {
            return;
        }
        Map<String, Object> map = (Map<String, Object>) raw;
        for (String key : List.of("slots", "items")) { // fixed slots, and the overflow list of contents that did not fit
            if (!(map.get(key) instanceof List<?> items)) {
                continue;
            }
            for (Object entry : items) {
                if (entry instanceof Map<?, ?> e && e.get("variant") instanceof Map<?, ?> variantTree) {
                    Tag variantTag = toTag(variantTree, registries);
                    Optional<ItemVariant> variant = MinecraftVariants.decodeItem(variantTag, registries);
                    ((Map<String, Object>) e).put("variant", variant.<Object>map(v -> v).orElse(variantTag));
                }
            }
        }
        if (map.get("fluid") instanceof Map<?, ?> fluid && fluid.get("id") instanceof String id) {
            Identifier.tryParse(id).ifPresent(i -> map.put("fluid", new FluidVariant(i, "")));
        }
    }
}
