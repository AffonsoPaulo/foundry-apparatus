package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Phase gates: schema v1 is complete from Phase 0, but some constructs only gain behavior later. A gated
 * construct is fully validated and accepted; when its feature key is not active, {@code FA-COMPAT-006}
 * (INFO) is emitted once per definition file and field. Owners of a feature add rows additively.
 */
public final class FeatureGate {

    /** Gated constructs (shared with the TypeScript validator). */
    public enum Construct {
        LOGIC("logic", "logic_runtime"),
        RECIPE_VARIABLE_CONDITION("recipe variable condition", "recipe_variable_conditions"),
        BUTTON_TOGGLE("foundry_apparatus:button_toggle", "button_toggle"),
        SCALING("scaling", "scaling"),
        CURIO_TRINKET("curio_trinket", "curio_trinket"),
        WALL_SHARING("wall_sharing", "wall_sharing"),
        VARIABLE_WIDGET("variable widget", "variable_widgets"),
        ANIMATED_VISUALS("animated visuals", "animated_visuals"),
        /** Data components on fluids need the loader's fluid stack; accepted and validated, matched once activated. */
        FLUID_COMPONENTS("fluid components", "fluid_components"),
        /** GUI v2 panels, panel and side configuration buttons and storage styles (spec 002 T045 activates them). */
        GUI_PANELS("gui panels", "gui_panels"),
        /** Per-widget styles (spec 002 T046 decides their shape and activates them). */
        WIDGET_STYLE("widget style", "widget_style");

        private final String label;
        private final String featureKey;

        Construct(String label, String featureKey) {
            this.label = label;
            this.featureKey = featureKey;
        }

        public String label() {
            return label;
        }

        public String featureKey() {
            return featureKey;
        }
    }

    private final DiagnosticCatalog catalog;
    private final Set<String> activeFeatures;
    private final Set<String> reported = new HashSet<>();

    public FeatureGate(DiagnosticCatalog catalog, Set<String> activeFeatures) {
        this.catalog = catalog;
        this.activeFeatures = Set.copyOf(activeFeatures);
    }

    /** Feature keys of every gated construct. */
    public static Map<Construct, String> table() {
        Map<Construct, String> table = new java.util.EnumMap<>(Construct.class);
        for (Construct c : Construct.values()) {
            table.put(c, c.featureKey());
        }
        return table;
    }

    /**
     * Records the use of a gated construct at {@code span}. Returns the {@code FA-COMPAT-006} diagnostic the
     * first time an inactive construct is used at a given file and field, empty otherwise.
     */
    public Optional<ValidationDiagnostic> use(Construct construct, SourceSpan span) {
        if (activeFeatures.contains(construct.featureKey())) {
            return Optional.empty();
        }
        String key = span.relativePath() + "\u0000" + span.fieldPath() + "\u0000" + construct.name();
        if (!reported.add(key)) {
            return Optional.empty();
        }
        return Optional.of(catalog.create(DiagnosticCodes.FA_COMPAT_006, span.withFieldPath(span.fieldPath()),
                Map.of("feature", construct.featureKey(), "field", construct.label())));
    }

    /** Convenience: adds the diagnostic, if any, to {@code out}. */
    public void use(Construct construct, SourceSpan span, List<ValidationDiagnostic> out) {
        use(construct, span).ifPresent(out::add);
    }
}
