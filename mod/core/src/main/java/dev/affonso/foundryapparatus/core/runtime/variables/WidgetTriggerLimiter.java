package dev.affonso.foundryapparatus.core.runtime.variables;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side limits on GUI button clicks ({@code widget_trigger}), counted in server ticks and kept per player (not per
 * screen, so reopening the screen does not reset them): each widget waits {@code max(widget cooldown, global cooldown)}
 * ticks between clicks, and a player gets at most {@link #BURST} clicks in any {@link #WINDOW} ticks across all widgets.
 */
public final class WidgetTriggerLimiter {

    public static final int BURST = 10;
    public static final int WINDOW = 20;

    public enum Verdict { ALLOWED, COOLDOWN, BURST }

    private record PlayerState(Map<String, Long> lastByWidget, ArrayDeque<Long> recent) {
    }

    private final Map<UUID, PlayerState> players = new HashMap<>();

    /** Records a click by {@code player} on {@code widgetKey} at {@code tick} if allowed; a refused click counts toward nothing. */
    public synchronized Verdict tryTrigger(UUID player, String widgetKey, long tick, int widgetCooldown, int globalCooldown) {
        PlayerState state = players.computeIfAbsent(player, p -> new PlayerState(new HashMap<>(), new ArrayDeque<>()));
        int cooldown = Math.max(widgetCooldown, globalCooldown);
        Long last = state.lastByWidget().get(widgetKey);
        if (last != null && tick - last < cooldown) {
            return Verdict.COOLDOWN;
        }
        while (!state.recent().isEmpty() && tick - state.recent().peekFirst() >= WINDOW) {
            state.recent().pollFirst();
        }
        if (state.recent().size() >= BURST) {
            return Verdict.BURST;
        }
        state.recent().addLast(tick);
        state.lastByWidget().put(widgetKey, tick);
        return Verdict.ALLOWED;
    }

    /** Forgets a player (on logout). */
    public synchronized void forget(UUID player) {
        players.remove(player);
    }
}
