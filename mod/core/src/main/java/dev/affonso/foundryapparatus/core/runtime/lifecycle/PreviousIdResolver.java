package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot.StartupModels;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Maps {@code previous_ids} to the current id of machines, auxiliary blocks and auxiliary items (validated by 001,
 * {@code FA-SCH-010}). Used for registry aliases and, as fallback, when decoding saved blocks, items and envelopes
 * ({@code FA-RT-013}).
 */
public final class PreviousIdResolver {

    private final Map<Identifier, Identifier> aliases;

    private PreviousIdResolver(Map<Identifier, Identifier> aliases) {
        this.aliases = Collections.unmodifiableMap(aliases);
    }

    public static PreviousIdResolver of(StartupModels models) {
        Map<Identifier, Identifier> map = new TreeMap<>();
        models.machines().values().forEach(m -> m.previousIds().forEach(old -> map.put(old, m.id())));
        models.blocks().values().forEach(b -> b.previousIds().forEach(old -> map.put(old, b.header().id())));
        models.items().values().forEach(i -> i.previousIds().forEach(old -> map.put(old, i.header().id())));
        return new PreviousIdResolver(map);
    }

    /** Current id for a former id, if any. */
    public Optional<Identifier> resolve(Identifier previousId) {
        return Optional.ofNullable(aliases.get(previousId));
    }

    /** Every alias (former id → current id), sorted. */
    public Map<Identifier, Identifier> aliases() {
        return aliases;
    }
}
