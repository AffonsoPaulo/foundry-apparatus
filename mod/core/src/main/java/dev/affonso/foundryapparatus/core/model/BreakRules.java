package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What happens to a machine's contents when it is broken ({@code on_break}), per resource type and, optionally, per
 * storage.
 *
 * <ul>
 *   <li>{@link Rule#DROP}: spilled on the ground (items as item entities, experience as orbs);</li>
 *   <li>{@link Rule#KEEP}: stored in the machine's item and restored when it is placed again;</li>
 *   <li>{@link Rule#DISCARD}: lost.</li>
 * </ul>
 *
 * <p>Fluids and energy cannot be dropped. A storage's own rule wins over its type's rule. Without {@code on_break}, items
 * and experience drop and fluids and energy stay in the item (like Mekanism and Thermal machines).
 */
public record BreakRules(Map<String, Rule> byType, Map<String, Rule> byStorage) {

    public enum Rule {
        DROP, KEEP, DISCARD;

        public static Optional<Rule> parse(String text) {
            try {
                return Optional.of(valueOf(text.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Resource types an author can set a rule for, in {@code on_break} order. */
    public static final List<String> TYPES = List.of("items", "fluids", "energy", "xp");
    /** Types whose contents can be spilled on the ground. */
    public static final List<String> DROPPABLE = List.of("items", "xp");

    public static final BreakRules DEFAULT = new BreakRules(Map.of("items", Rule.DROP, "fluids", Rule.KEEP, "energy", Rule.KEEP,
            "xp", Rule.DROP), Map.of());

    public BreakRules {
        byType = Map.copyOf(byType);
        byStorage = Map.copyOf(byStorage);
    }

    /** A preset for every type: {@code drop} spills items and experience and loses fluids and energy. */
    public static BreakRules preset(Rule rule) {
        Map<String, Rule> map = new LinkedHashMap<>();
        for (String type : TYPES) {
            map.put(type, rule == Rule.DROP && !DROPPABLE.contains(type) ? Rule.DISCARD : rule);
        }
        return new BreakRules(map, Map.of());
    }

    /** The {@code on_break} type key of a resource type ({@code foundry_apparatus:item} → {@code items}), if it has one. */
    public static Optional<String> typeKey(Identifier resourceType) {
        if (!resourceType.namespace().equals("foundry_apparatus")) {
            return Optional.empty();
        }
        return switch (resourceType.path()) {
            case "item" -> Optional.of("items");
            case "fluid" -> Optional.of("fluids");
            case "energy" -> Optional.of("energy");
            case "xp" -> Optional.of("xp");
            default -> Optional.empty();
        };
    }

    /**
     * The rule for one storage: its own, else its type's. Redstone signals are not contents and are discarded; resource
     * types from other mods are kept, so nothing is lost before their integration says otherwise.
     */
    public Rule rule(StorageSlotSpec storage) {
        Rule own = byStorage.get(storage.id());
        if (own != null) {
            return own;
        }
        Optional<String> type = typeKey(storage.resourceType());
        if (type.isPresent()) {
            return byType.getOrDefault(type.get(), DEFAULT.byType().get(type.get()));
        }
        return storage.resourceType().equals(Identifier.of("foundry_apparatus", "redstone")) ? Rule.DISCARD : Rule.KEEP;
    }

    /** True when at least one storage keeps its contents in the item. */
    public boolean keepsAnything(List<StorageSlotSpec> storages) {
        return storages.stream().anyMatch(s -> rule(s) == Rule.KEEP);
    }

    /** Stable text for the startup digest. */
    public String digest() {
        StringBuilder sb = new StringBuilder();
        new java.util.TreeMap<>(byType).forEach((k, v) -> sb.append(k).append('=').append(v.key()).append(';'));
        sb.append('|');
        new java.util.TreeMap<>(byStorage).forEach((k, v) -> sb.append(k).append('=').append(v.key()).append(';'));
        return sb.toString();
    }
}
