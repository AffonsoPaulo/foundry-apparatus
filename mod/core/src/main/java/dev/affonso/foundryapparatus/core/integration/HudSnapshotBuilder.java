package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot.Resource;
import dev.affonso.foundryapparatus.core.integration.HudInspectionSnapshot.Variable;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Builds the {@link HudInspectionSnapshot} with its bounds (spec 004 T018): at most 8 storages and 8 variables, only
 * variables declared {@code hud_visible}, and text cut short, so one response stays well under 2 KiB.
 */
public final class HudSnapshotBuilder {

    public static final int MAX_STORAGES = 8;
    public static final int MAX_VARIABLES = 8;
    /** Longest storage id, variable name or value kept, in characters. */
    public static final int MAX_TEXT = 32;
    /** Longest unit kept, in characters. */
    public static final int MAX_UNIT = 8;

    private HudSnapshotBuilder() {
    }

    /**
     * @param definitions the machine's variables in declaration order
     * @param values their current values by name, already formatted as the machine's screen shows them (unit included);
     *     a missing value shows the variable's default
     */
    public static HudInspectionSnapshot build(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
            int totalDurationTicks, List<Resource> storages, List<VariableDefinition> definitions, Map<String, String> values) {
        List<Resource> kept = new ArrayList<>();
        for (Resource r : storages) {
            if (kept.size() == MAX_STORAGES) {
                break;
            }
            kept.add(new Resource(cut(r.storageId()), r.type(), r.substance(), Math.max(0, r.amount()), Math.max(0, r.capacity()),
                    r.unit().length() <= MAX_UNIT ? r.unit() : r.unit().substring(0, MAX_UNIT)));
        }
        List<Variable> visible = new ArrayList<>();
        for (VariableDefinition d : definitions) {
            if (!d.hudVisible()) {
                continue;
            }
            if (visible.size() == MAX_VARIABLES) {
                break;
            }
            visible.add(new Variable(cut(d.name()), cut(Optional.ofNullable(values.get(d.name())).orElseGet(() -> format(defaultOf(d))))));
        }
        return new HudInspectionSnapshot(apparatusId, formed, cut(state), cut(reasonCode), Math.max(0, progressTicks),
                Math.max(0, totalDurationTicks), kept, visible);
    }

    private static Object defaultOf(VariableDefinition d) {
        return switch (d) {
            case VariableDefinition.NumberVariable n -> n.defaultValue();
            case VariableDefinition.BooleanVariable b -> b.defaultValue();
            case VariableDefinition.StringVariable s -> s.defaultValue();
        };
    }

    static String format(Object value) {
        if (value instanceof Double d) {
            return d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString(d.longValue()) : String.format(java.util.Locale.ROOT, "%.2f", d);
        }
        return String.valueOf(value);
    }

    private static String cut(String text) {
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }
}
