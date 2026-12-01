package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;

/**
 * Everything a validator needs for one load: diagnostics sink, limits, environment, feature gates and fuzzy
 * matching. Single-threaded.
 */
public record ValidationContext(DiagnosticCollector out, DefensiveLimits limits, LoadEnvironment environment,
        FeatureGate gate, FuzzyIdMatcher fuzzy) {

    /** A fresh context using the bundled catalog. */
    public static ValidationContext create(LoadEnvironment environment, DefensiveLimits limits) {
        DiagnosticCatalog catalog = DiagnosticCatalog.bundled();
        return new ValidationContext(new DiagnosticCollector(catalog), limits, environment,
                new FeatureGate(catalog, environment.activeFeatures()),
                new FuzzyIdMatcher(limits.maxFuzzyEditDistance(), limits.maxFuzzySuggestions()));
    }

    public ObjectReader reader(dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject object) {
        return new ObjectReader(object, out, fuzzy);
    }
}
