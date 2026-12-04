package dev.affonso.foundryapparatus.core.runtime.gui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How the side configuration groups a machine's storages for the player. The machine always keeps one mode per storage
 * and face; grouping only changes what a tab shows and what a click on a face sets.
 *
 * <ul>
 *   <li>{@link Group#STORAGE}: one tab per storage; a face cycles input, output, both, blocked for that storage
 *       (Industrial Foregoing).</li>
 *   <li>{@link Group#TYPE}: one tab per resource type (items, fluids, energy...); a face cycles through the storages of
 *       that type (each exposed in its own direction), all of them, and blocked (Mekanism).</li>
 *   <li>{@link Group#MACHINE}: one tab; a face cycles input, output, both, blocked, applied to every storage as far as
 *       its direction allows (Thermal).</li>
 * </ul>
 */
public final class SideGrouping {

    public enum Group { STORAGE, TYPE, MACHINE }

    /**
     * A storage as the side configuration sees it: id, resource kind ({@code item}, {@code fluid}...), direction and the
     * modes its faces may take ({@code automation.side_modes}; all four unless declared).
     */
    public record Member(String id, String kind, String direction, List<String> modes) {

        public Member(String id, String kind, String direction) {
            this(id, kind, direction, MODES);
        }

        public Member {
            modes = modes.isEmpty() ? MODES : List.copyOf(modes);
        }

        public boolean allows(String mode) {
            return modes.contains(mode);
        }

        /** The mode that exposes this storage the way it works: {@code IN}, {@code OUT} or {@code BOTH}. */
        public String naturalMode() {
            return switch (direction.toUpperCase(Locale.ROOT)) {
                case "IN" -> "IN";
                case "OUT" -> "OUT";
                default -> "BOTH";
            };
        }

        /**
         * What a mode really does for this storage: an input storage set to output (or an output storage set to input)
         * exposes nothing, so it counts as blocked.
         */
        public String effective(String mode) {
            return switch (naturalMode()) {
                case "IN" -> mode.equals("IN") || mode.equals("BOTH") ? "IN" : "NONE";
                case "OUT" -> mode.equals("OUT") || mode.equals("BOTH") ? "OUT" : "NONE";
                default -> mode;
            };
        }
    }

    public static final List<String> MODES = List.of("IN", "OUT", "BOTH", "NONE");
    /** TYPE option: every storage of the type exposed. */
    public static final String ALL = "ALL";
    /** TYPE option prefix: one storage exposed ({@code storage:<id>}). */
    public static final String STORAGE_PREFIX = "storage:";

    private SideGrouping() {
    }

    public static Group parse(String text) {
        try {
            return Group.valueOf(text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Group.TYPE;
        }
    }

    /** The storages shown together with {@code selected}, in definition order. */
    public static List<Member> group(Group group, List<Member> all, String selected) {
        Member chosen = all.stream().filter(m -> m.id().equals(selected)).findFirst().orElse(null);
        if (chosen == null) {
            return List.of();
        }
        return switch (group) {
            case STORAGE -> List.of(chosen);
            case TYPE -> all.stream().filter(m -> m.kind().equals(chosen.kind())).toList();
            case MACHINE -> List.copyOf(all);
        };
    }

    /** One storage per tab: the first storage of each group, in definition order. */
    public static List<Member> tabs(Group group, List<Member> all) {
        List<Member> result = new ArrayList<>();
        for (Member m : all) {
            boolean seen = result.stream().anyMatch(t -> group(group, all, t.id()).contains(m));
            if (!seen) {
                result.add(m);
            }
        }
        return result;
    }

    /**
     * The choices a face of this group cycles through, in order: only those every member allows (a choice that would give a
     * storage a mode outside its {@code side_modes} is left out).
     */
    public static List<String> options(Group group, List<Member> members) {
        List<String> all = switch (group) {
            case STORAGE, MACHINE -> MODES;
            case TYPE -> {
                List<String> options = new ArrayList<>();
                members.forEach(m -> options.add(STORAGE_PREFIX + m.id()));
                if (members.size() > 1) {
                    options.add(ALL);
                }
                options.add("NONE");
                yield options;
            }
        };
        List<String> allowed = new ArrayList<>();
        for (String option : all) {
            boolean ok = true;
            for (Map.Entry<String, String> e : apply(group, members, option).entrySet()) {
                Member m = members.stream().filter(x -> x.id().equals(e.getKey())).findFirst().orElseThrow();
                ok &= m.allows(e.getValue());
            }
            if (ok) {
                allowed.add(option);
            }
        }
        return allowed.isEmpty() ? List.of(current(group, members, Map.of())) : allowed;
    }

    /**
     * What the face shows now, from each member's mode on it ({@code modes}: storage id to mode). A TYPE face that
     * matches no choice exactly (two storages, but not all, exposed) shows {@code ALL}.
     */
    public static String current(Group group, List<Member> members, Map<String, String> modes) {
        switch (group) {
            case STORAGE:
                // the mode the player picked for this storage, as Industrial Foregoing shows it
                return members.isEmpty() ? "NONE" : modes.getOrDefault(members.get(0).id(), "NONE");
            case MACHINE: {
                boolean in = false;
                boolean out = false;
                for (Member m : members) {
                    String mode = m.effective(modes.getOrDefault(m.id(), "NONE"));
                    in |= mode.equals("IN") || mode.equals("BOTH");
                    out |= mode.equals("OUT") || mode.equals("BOTH");
                }
                return in && out ? "BOTH" : in ? "IN" : out ? "OUT" : "NONE";
            }
            default: {
                List<Member> open = members.stream().filter(m -> !m.effective(modes.getOrDefault(m.id(), "NONE")).equals("NONE")).toList();
                return open.isEmpty() ? "NONE" : open.size() == 1 ? STORAGE_PREFIX + open.get(0).id() : ALL;
            }
        }
    }

    /** The choice after (or before, {@code step} -1) the current one. */
    public static String step(Group group, List<Member> members, Map<String, String> modes, int step) {
        List<String> options = options(group, members);
        int index = options.indexOf(current(group, members, modes));
        if (index < 0) {
            return options.get(step > 0 ? 0 : options.size() - 1); // shown choice not allowed (any more): start from the ends
        }
        return options.get(Math.floorMod(index + step, options.size()));
    }

    /** The mode each member gets on the face for a choice: storage id to mode, for every member. */
    public static Map<String, String> apply(Group group, List<Member> members, String choice) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Member m : members) {
            String mode = switch (group) {
                case STORAGE -> MODES.contains(choice) ? choice : "NONE";
                case MACHINE -> machineMode(m, choice);
                case TYPE -> choice.equals(ALL) || choice.equals(STORAGE_PREFIX + m.id()) ? m.naturalMode() : "NONE";
            };
            result.put(m.id(), mode);
        }
        return result;
    }

    /** A machine-wide mode narrowed to what the storage can do: an input storage never becomes an output. */
    private static String machineMode(Member m, String choice) {
        String natural = m.naturalMode();
        return switch (choice) {
            case "IN" -> natural.equals("OUT") ? "NONE" : "IN";
            case "OUT" -> natural.equals("IN") ? "NONE" : "OUT";
            case "BOTH" -> natural;
            default -> "NONE";
        };
    }
}
