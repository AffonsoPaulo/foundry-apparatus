package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Optional;

/**
 * A creative inventory tab the pack declares ({@code creative_tabs/}): its title, icon, place among the pack's tabs and
 * contents. Contents may be the pack's own machines, blocks and items or any other item in the game; ids that are not
 * in the game are left out when the tab is shown. Pack content listed in a tab of the pack leaves the default tab.
 *
 * @param icon     the item drawn on the tab (absent: the first content, else a furnace)
 * @param order    tabs are sorted by order, then by id; the pack's tabs come after the game's own
 */
public record CreativeTabDefinition(DefinitionHeader header, String displayName, Optional<Entry> icon, int order,
        List<Entry> contents) {

    /** The most entries one tab may list. */
    public static final int MAX_CONTENTS = 1024;

    /** One listed item id, with where it is written (for diagnostics). */
    public record Entry(Identifier id, SourceSpan span) {
    }

    public CreativeTabDefinition {
        contents = List.copyOf(contents);
    }

    public Identifier id() {
        return header.id();
    }
}
