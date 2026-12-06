package dev.affonso.foundryapparatus.core.integration.viewer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * The multiblock previews a recipe viewer keeps ready (spec 004 T015, {@code integrations.recipe_viewer.preview_cache_entries}):
 * least recently used first out, built on first use. A capacity of {@code 0} keeps nothing (built again every time).
 * The key should include what the preview was built from (machine and sync generation), so a resync never shows a
 * stale one; {@link #clear()} drops everything.
 */
public final class PreviewCache<K, V> {

    private final IntSupplier capacity;
    private final LinkedHashMap<K, V> entries = new LinkedHashMap<>(16, 0.75f, true);

    public PreviewCache(IntSupplier capacity) {
        this.capacity = capacity;
    }

    public synchronized V get(K key, Supplier<V> build) {
        int max = Math.max(0, capacity.getAsInt());
        if (max == 0) {
            entries.clear();
            return build.get();
        }
        V value = entries.get(key);
        if (value == null) {
            value = build.get();
            entries.put(key, value);
        }
        while (entries.size() > max) {
            K eldest = entries.keySet().iterator().next();
            entries.remove(eldest);
        }
        return value;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized void clear() {
        entries.clear();
    }

    synchronized Map<K, V> snapshot() {
        return new LinkedHashMap<>(entries);
    }
}
