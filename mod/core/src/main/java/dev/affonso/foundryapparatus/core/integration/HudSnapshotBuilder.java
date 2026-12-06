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
    /** Most machines a shared-wall line names. */
    public static final int MAX_WALL_OWNERS = 4;
    /** Largest encoded response, in bytes. */
    public static final int MAX_RESPONSE_BYTES = 2048;
    public static final int MAX_LINES = dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINES;
    public static final int MAX_LINE_ARGS = dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_ARGS;
    /** Longest extra-line text (literal or translation key) kept, in characters. */
    public static final int MAX_LINE_TEXT = dev.affonso.foundryapparatus.core.model.InspectionRules.MAX_LINE_TEXT;

    private HudSnapshotBuilder() {
    }

    /**
     * @param definitions the machine's variables in declaration order
     * @param values their current values by name, already formatted as the machine's screen shows them (unit included);
     *     a missing value shows the variable's default
     */
    public static HudInspectionSnapshot build(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
            int totalDurationTicks, List<Resource> storages, List<VariableDefinition> definitions, Map<String, String> values) {
        return build(apparatusId, formed, state, reasonCode, progressTicks, totalDurationTicks, storages, definitions, values,
                dev.affonso.foundryapparatus.core.model.InspectionRules.FULL);
    }

    /**
     * With the machine's {@code inspection} rules: a storage list keeps those storages in that order, a variable list those
     * variables (hud_visible or not: the author named them), extra lines get the current values of their variables.
     *
     * @param values the current value of every variable the rules may show, formatted
     */
    public static HudInspectionSnapshot build(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
            int totalDurationTicks, List<Resource> storages, List<VariableDefinition> definitions, Map<String, String> values,
            dev.affonso.foundryapparatus.core.model.InspectionRules rules) {
        if (rules.storages().isPresent()) {
            List<Resource> ordered = new ArrayList<>();
            for (String id : rules.storages().get()) {
                storages.stream().filter(r -> r.storageId().equals(id)).findFirst().ifPresent(ordered::add);
            }
            storages = ordered;
        }
        List<VariableDefinition> shown = definitions;
        if (rules.variables().isPresent()) {
            shown = new ArrayList<>();
            for (String name : rules.variables().get()) {
                for (VariableDefinition d : definitions) {
                    if (d.name().equals(name)) {
                        shown.add(d);
                    }
                }
            }
        }
        List<HudInspectionSnapshot.Line> lines = new ArrayList<>();
        for (dev.affonso.foundryapparatus.core.model.InspectionRules.Line l : rules.lines()) {
            if (lines.size() == MAX_LINES) {
                break;
            }
            List<String> args = new ArrayList<>();
            for (String name : l.with()) {
                if (args.size() == MAX_LINE_ARGS) {
                    break;
                }
                String value = values.get(name);
                if (value == null) {
                    value = definitions.stream().filter(d -> d.name().equals(name)).findFirst().map(d -> format(defaultOf(d))).orElse("");
                }
                args.add(cut(value));
            }
            String text = l.translate().or(l::text).orElse("");
            lines.add(new HudInspectionSnapshot.Line(l.translate().isPresent(),
                    text.length() <= MAX_LINE_TEXT ? text : text.substring(0, MAX_LINE_TEXT), args));
        }
        HudInspectionSnapshot base = buildDefault(apparatusId, formed, state, reasonCode, progressTicks, totalDurationTicks, storages,
                shown, values, rules.variables().isPresent());
        HudInspectionSnapshot.Parts parts = new HudInspectionSnapshot.Parts(rules.state(), rules.reason(), rules.progress(),
                rules.replacesHostStorages(), rules.sharedWalls());
        // one response stays within 2 KiB: the extra lines go first, last one first
        while (true) {
            HudInspectionSnapshot s = new HudInspectionSnapshot(base.apparatusId(), base.formed(), base.state(), base.reasonCode(),
                    base.progressTicks(), base.totalDurationTicks(), base.storages(), base.variables(), parts, lines);
            if (lines.isEmpty() || s.encode().length <= MAX_RESPONSE_BYTES) {
                return s;
            }
            lines = lines.subList(0, lines.size() - 1);
        }
    }

    private static HudInspectionSnapshot buildDefault(Identifier apparatusId, boolean formed, String state, String reasonCode,
            int progressTicks, int totalDurationTicks, List<Resource> storages, List<VariableDefinition> definitions,
            Map<String, String> values, boolean listed) {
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
            if (!listed && !d.hudVisible()) {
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

    /**
     * The snapshot of a block several wall-sharing multiblocks own, naming them (at most {@link #MAX_WALL_OWNERS}, and only
     * if the machine shows shared walls). Still within 2 KiB: the extra lines give way first, then the last owners.
     */
    public static HudInspectionSnapshot withSharedWith(HudInspectionSnapshot s, List<Identifier> owners) {
        if (!s.parts().sharedWalls() || owners.size() < 2) {
            return s;
        }
        HudInspectionSnapshot out = s.withSharedWith(owners);
        while (out.encode().length > MAX_RESPONSE_BYTES && !out.lines().isEmpty()) {
            out = new HudInspectionSnapshot(out.apparatusId(), out.formed(), out.state(), out.reasonCode(), out.progressTicks(),
                    out.totalDurationTicks(), out.storages(), out.variables(), out.parts(), out.lines().subList(0, out.lines().size() - 1),
                    out.sharedWith());
        }
        while (out.encode().length > MAX_RESPONSE_BYTES && !out.sharedWith().isEmpty()) {
            out = out.withSharedWith(out.sharedWith().subList(0, out.sharedWith().size() - 1));
        }
        return out;
    }
}
