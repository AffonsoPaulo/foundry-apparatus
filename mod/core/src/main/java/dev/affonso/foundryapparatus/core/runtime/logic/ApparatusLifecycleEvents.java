package dev.affonso.foundryapparatus.core.runtime.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import java.util.Optional;

/**
 * What happens in a machine that its logic can react to: a recipe started or completed, the operational state changed,
 * the structure formed or came apart, a variable changed. The machine publishes them only while a listener is installed
 * (machine logic installs one when the definition declares logic), so a machine without logic builds no event at all.
 */
public final class ApparatusLifecycleEvents {

    private ApparatusLifecycleEvents() {
    }

    public enum Kind { RECIPE_STARTED, RECIPE_COMPLETED, STATE_CHANGED, STRUCTURE_FORMED, STRUCTURE_DISASSEMBLED, VARIABLE_CHANGED }

    /**
     * One event. {@code recipe} is set for recipe events, {@code from}/{@code to} (state names) for state changes, and
     * {@code variable} for variable changes; the other fields are empty.
     */
    public record Event(Kind kind, Optional<Identifier> recipe, String from, String to, String variable) {

        public static Event recipe(Kind kind, Identifier recipe) {
            return new Event(kind, Optional.of(recipe), "", "", "");
        }

        public static Event state(String from, String to) {
            return new Event(Kind.STATE_CHANGED, Optional.empty(), from, to, "");
        }

        public static Event structure(boolean formed) {
            return new Event(formed ? Kind.STRUCTURE_FORMED : Kind.STRUCTURE_DISASSEMBLED, Optional.empty(), "", "", "");
        }

        public static Event variable(String name) {
            return new Event(Kind.VARIABLE_CHANGED, Optional.empty(), "", "", name);
        }
    }

    /** Receives a machine's events, on the thread that changed it (the server thread). */
    @FunctionalInterface
    public interface Listener {
        void onEvent(ApparatusInstance machine, Event event);
    }
}
