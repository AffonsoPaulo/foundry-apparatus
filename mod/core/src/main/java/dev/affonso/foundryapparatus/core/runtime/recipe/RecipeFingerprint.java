package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * What a recipe does, without where it was written: two documents that differ only in formatting, key order, comments
 * or line positions have the same fingerprint; a change of inputs, outputs, duration, chances or conditions changes it.
 */
public final class RecipeFingerprint {

    private RecipeFingerprint() {
    }

    public static String of(MachineRecipe recipe) {
        StringBuilder sb = new StringBuilder();
        append(recipe, sb);
        return sb.toString();
    }

    private static void append(Object value, StringBuilder sb) {
        switch (value) {
            case null -> sb.append("null");
            case SourceSpan ignored -> sb.append('_'); // where it was written does not change what it does
            case Record record -> {
                sb.append(record.getClass().getSimpleName()).append('{');
                for (RecordComponent component : record.getClass().getRecordComponents()) {
                    sb.append(component.getName()).append('=');
                    try {
                        append(component.getAccessor().invoke(record), sb);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException("cannot read " + component, e);
                    }
                    sb.append(';');
                }
                sb.append('}');
            }
            case Optional<?> optional -> append(optional.orElse(null), sb);
            case OptionalDouble d -> sb.append(d.isPresent() ? String.valueOf(d.getAsDouble()) : "null");
            case OptionalInt i -> sb.append(i.isPresent() ? String.valueOf(i.getAsInt()) : "null");
            case OptionalLong l -> sb.append(l.isPresent() ? String.valueOf(l.getAsLong()) : "null");
            case Map<?, ?> map -> {
                sb.append('{');
                map.entrySet().stream().map(e -> {
                    StringBuilder entry = new StringBuilder();
                    append(e.getKey(), entry);
                    entry.append(':');
                    append(e.getValue(), entry);
                    return entry.toString();
                }).sorted().forEach(e -> sb.append(e).append(','));
                sb.append('}');
            }
            case Collection<?> collection -> {
                sb.append('[');
                collection.forEach(item -> {
                    append(item, sb);
                    sb.append(',');
                });
                sb.append(']');
            }
            default -> sb.append(value);
        }
    }
}
