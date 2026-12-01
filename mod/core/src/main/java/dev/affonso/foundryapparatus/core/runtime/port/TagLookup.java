package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.api.Identifier;

/** Tag membership supplied by the platform (tags only exist after the game loaded its data). */
public interface TagLookup {

    boolean itemHasTag(Identifier item, Identifier tag);

    boolean fluidHasTag(Identifier fluid, Identifier tag);

    /** No tag membership at all (tests). */
    TagLookup NONE = new TagLookup() {
        @Override
        public boolean itemHasTag(Identifier item, Identifier tag) {
            return false;
        }

        @Override
        public boolean fluidHasTag(Identifier fluid, Identifier tag) {
            return false;
        }
    };
}
