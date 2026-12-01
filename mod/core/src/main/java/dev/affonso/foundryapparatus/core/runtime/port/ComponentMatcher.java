package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;

/**
 * Decides whether a variant satisfies declared data components. Only the platform can decode component values (game
 * codecs and registries), so {@code :core} delegates: partial match by default (listed components present with equal
 * values), exact match when {@link ComponentSpec#strict()}.
 */
public interface ComponentMatcher {

    boolean matches(ItemVariant variant, ComponentSpec components);

    boolean matches(FluidVariant variant, ComponentSpec components);

    /**
     * Matcher for tests: an empty spec always matches; otherwise the variant's components string must equal the spec
     * JSON (strict) or contain it (partial).
     */
    ComponentMatcher TEXTUAL = new ComponentMatcher() {
        @Override
        public boolean matches(ItemVariant variant, ComponentSpec components) {
            return test(variant.components(), components);
        }

        @Override
        public boolean matches(FluidVariant variant, ComponentSpec components) {
            return test(variant.components(), components);
        }

        private boolean test(String actual, ComponentSpec spec) {
            if (spec.isEmpty()) {
                return true;
            }
            return spec.strict() ? actual.equals(spec.json()) : actual.contains(spec.json().substring(1, spec.json().length() - 1));
        }
    };
}
