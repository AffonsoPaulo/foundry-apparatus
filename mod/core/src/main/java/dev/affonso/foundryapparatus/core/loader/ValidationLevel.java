package dev.affonso.foundryapparatus.core.loader;

import java.util.Locale;
import java.util.Optional;

/**
 * How deep a validation goes. Each level includes the previous ones, so a quick check never hides the result of a
 * deeper one: it only stops earlier. The game always validates at {@link #FULL}; the lower levels serve authoring tools
 * (CLI, editor, an author's CI) that want fast feedback.
 */
public enum ValidationLevel {
    /** JSON/JSONC syntax, file size and depth, folder layout and file names (definitions and assets). */
    SYNTAX("syntax", "fields and types, references, assets and game ids"),
    /** Plus fields, types, allowed values, identifiers, load conditions and duplicate ids. */
    SCHEMA("schema", "references between files, assets and game ids"),
    /** Plus references between pack files (recipes, machines, GUIs, logic, hatches) and pre-flight rules. */
    REFERENCES("references", "assets and game ids"),
    /** Plus every asset: models, textures, blockstates, animations, languages, sounds. */
    ASSETS("assets", "game ids, tags, data components and assets of other mods (they need the game)"),
    /** Everything the pack folder alone can tell; the game then adds validation pass 2. */
    FULL("full", "game ids, tags, data components and assets of other mods (they need the game)");

    private final String id;
    private final String notChecked;

    ValidationLevel(String id, String notChecked) {
        this.id = id;
        this.notChecked = notChecked;
    }

    public String id() {
        return id;
    }

    /** What this level leaves out, for reports ("validated up to schema; not checked: ..."). */
    public String notChecked() {
        return notChecked;
    }

    public boolean includes(ValidationLevel other) {
        return ordinal() >= other.ordinal();
    }

    public static Optional<ValidationLevel> parse(String text) {
        for (ValidationLevel level : values()) {
            if (level.id.equals(text.toLowerCase(Locale.ROOT))) {
                return Optional.of(level);
            }
        }
        return Optional.empty();
    }
}
