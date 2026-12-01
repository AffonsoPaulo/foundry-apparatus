package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.loader.ExternalReferences;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Validation pass 2, game side: decodes every declared data component value with the game's codecs. An invalid value
 * is {@code FA-REF-005} and disables only its element. Elements already disabled (for example by an unknown component
 * type, {@code FA-REF-004}) are skipped so one mistake is reported once.
 */
public final class ComponentValuePass {

    /** Decodes a spec; the error message when the value is invalid. */
    @FunctionalInterface
    public interface ComponentDecoder {
        Optional<String> error(ComponentSpec spec, boolean patch);
    }

    private ComponentValuePass() {
    }

    public static LoadSnapshot apply(LoadSnapshot pass2, ComponentDecoder decoder) {
        DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
        Set<String> disabled = new TreeSet<>();
        for (ExternalReferences.ComponentUse use : ExternalReferences.componentUses(pass2.startupModels(),
                pass2.reloadable().recipes().values())) {
            if (pass2.disabledElements().contains(use.elementKey())) {
                continue;
            }
            Optional<String> error = decoder.error(use.spec(), use.patch());
            if (error.isPresent()) {
                out.report(DiagnosticCodes.FA_REF_005, use.spec().span(), Map.of("field", "components", "detail", error.get()));
                disabled.add(use.elementKey());
            }
        }
        if (out.diagnostics().isEmpty()) {
            return pass2;
        }
        return FoundryPackLoader.withFindings(pass2, pass2.pass(), out.diagnostics(), disabled);
    }
}
