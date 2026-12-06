package dev.affonso.foundryapparatus.core.runtime.visual;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The cosmetic effects of one server tick, grouped by the anchor they play at (spec 003 FR-017): every effect of a tick
 * at one anchor leaves in one message, an identical effect queued twice in the tick is sent once, and past
 * {@code maxPerAnchor} distinct effects the rest of the tick's effects at that anchor are dropped. Kept free of the game
 * so the grouping is tested; the game side keys it by dimension and block and drains it once per tick.
 *
 * @param <K> where effects play (an anchor)
 * @param <E> one effect; equal effects are the same effect
 */
public final class EffectBatch<K, E> {

    /** What one anchor sends this tick. */
    public record Batch<K, E>(K anchor, List<E> effects) {
        public Batch {
            effects = List.copyOf(effects);
        }
    }

    private final int maxPerAnchor;
    private final Map<K, Set<E>> pending = new LinkedHashMap<>();
    private int dropped;

    public EffectBatch(int maxPerAnchor) {
        if (maxPerAnchor < 1) {
            throw new IllegalArgumentException("maxPerAnchor must be at least 1");
        }
        this.maxPerAnchor = maxPerAnchor;
    }

    /**
     * Queues {@code effect} at {@code anchor}. Returns whether it will be sent: true too for a repeat already queued this
     * tick (it is merged), false when the anchor already has {@code maxPerAnchor} effects this tick.
     */
    public boolean add(K anchor, E effect) {
        return add(anchor, effect, maxPerAnchor);
    }

    /** As above, with this tick's cap for the anchor ({@code cap}, never above {@code maxPerAnchor}; a server setting). */
    public boolean add(K anchor, E effect, int cap) {
        Set<E> effects = pending.computeIfAbsent(anchor, k -> new LinkedHashSet<>());
        if (effects.contains(effect)) {
            return true;
        }
        if (effects.size() >= Math.min(Math.max(1, cap), maxPerAnchor)) {
            dropped++;
            return false;
        }
        effects.add(effect);
        return true;
    }

    /** The tick's batches, in the order their anchors first queued an effect; empties the batch for the next tick. */
    public List<Batch<K, E>> drain() {
        List<Batch<K, E>> out = new ArrayList<>(pending.size());
        pending.forEach((anchor, effects) -> out.add(new Batch<>(anchor, new ArrayList<>(effects))));
        pending.clear();
        dropped = 0;
        return out;
    }

    /** Effects dropped over the cap since the last {@link #drain()}. */
    public int dropped() {
        return dropped;
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }
}
