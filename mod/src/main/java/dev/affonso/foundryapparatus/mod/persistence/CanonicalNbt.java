package dev.affonso.foundryapparatus.mod.persistence;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * Canonical SNBT: compound keys are written in sorted order at every depth. {@link CompoundTag} is backed by a
 * {@code HashMap}, so its own string form is not a reliable identity; this one is (two equal tags always produce the same
 * text), which is what item and fluid variants use to decide whether stacks are the same.
 */
public final class CanonicalNbt {

    private CanonicalNbt() {
    }

    public static String write(Tag tag) {
        StringBuilder sb = new StringBuilder();
        write(tag, sb);
        return sb.toString();
    }

    private static void write(Tag tag, StringBuilder sb) {
        if (tag instanceof CompoundTag compound) {
            List<String> keys = new ArrayList<>(compound.getAllKeys());
            keys.sort(null);
            sb.append('{');
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(StringTag.quoteAndEscape(keys.get(i))).append(':');
                write(compound.get(keys.get(i)), sb);
            }
            sb.append('}');
        } else if (tag instanceof ListTag list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                write(list.get(i), sb);
            }
            sb.append(']');
        } else if (tag instanceof CollectionTag<?>) {
            sb.append(tag); // numeric arrays: element order is significant, the vanilla form is canonical
        } else {
            sb.append(tag);
        }
    }
}
