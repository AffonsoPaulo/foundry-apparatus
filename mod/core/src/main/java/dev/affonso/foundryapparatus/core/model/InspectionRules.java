package dev.affonso.foundryapparatus.core.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What an inspection HUD (Jade) shows for one machine ({@code inspection}, spec 004 FR-023): a ready profile
 * ({@code full}, {@code compact}, {@code minimal}, {@code hidden}) or the parts one by one.
 *
 * @param storages the storages to list, in this order; empty means "the default": every storage the HUD mod can't read by
 *     itself (addon types, experience, and everything on a structure's other blocks), next to the HUD mod's own item,
 *     fluid and energy lines. A list (even empty) replaces the HUD mod's own storage lines on the machine's block.
 * @param variables the variables to list, in this order; empty means every {@code hud_visible} variable
 * @param lines extra lines, at most {@link #MAX_LINES}
 * @param sharedWalls on a block that several wall-sharing multiblocks own, list which machines share it
 */
public record InspectionRules(boolean state, boolean reason, boolean progress, Optional<List<String>> storages,
        Optional<List<String>> variables, List<Line> lines, boolean sharedWalls) {

    public static final int MAX_LINES = 4;
    public static final int MAX_LINE_TEXT = 64;
    public static final int MAX_LINE_ARGS = 4;

    /** Everything: the default when a machine declares nothing. */
    public static final InspectionRules FULL = new InspectionRules(true, true, true, Optional.empty(), Optional.empty(), List.of());
    /** State, reason and progress; no storages and no variables. */
    public static final InspectionRules COMPACT = new InspectionRules(true, true, true, Optional.of(List.of()), Optional.of(List.of()), List.of(), false);
    /** The state alone. */
    public static final InspectionRules MINIMAL = new InspectionRules(true, false, false, Optional.of(List.of()), Optional.of(List.of()), List.of(), false);
    /** Nothing beyond the block's name and mod. */
    public static final InspectionRules HIDDEN = new InspectionRules(false, false, false, Optional.of(List.of()), Optional.of(List.of()), List.of(), false);

    /** Shared walls listed (the default). */
    public InspectionRules(boolean state, boolean reason, boolean progress, Optional<List<String>> storages,
            Optional<List<String>> variables, List<Line> lines) {
        this(state, reason, progress, storages, variables, lines, true);
    }

    public InspectionRules {
        Objects.requireNonNull(storages, "storages");
        Objects.requireNonNull(variables, "variables");
        storages = storages.map(List::copyOf);
        variables = variables.map(List::copyOf);
        lines = List.copyOf(lines);
    }

    /** Whether the author picked the storages, so the HUD mod's own storage lines give way to this list. */
    public boolean replacesHostStorages() {
        return storages.isPresent();
    }

    /**
     * One extra line: a literal {@code text}, or a translation key ({@code translate}) filled with the current values of
     * the named variables ({@code with}).
     */
    public record Line(Optional<String> text, Optional<String> translate, List<String> with) {
        public Line {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(translate, "translate");
            with = List.copyOf(with);
        }
    }
}
