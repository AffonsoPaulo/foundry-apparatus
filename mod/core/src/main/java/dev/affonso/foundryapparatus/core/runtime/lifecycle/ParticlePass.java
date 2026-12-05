package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.StateEffects;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Validation pass 2, game side: every particle a machine gives off ({@code visual.particles}) must be one the game knows
 * and can show without extra data. A problem is {@code FA-RT-062}, a warning: particles are cosmetic, so the machine
 * stays and only that emitter is skipped (spec 003 T046).
 */
public final class ParticlePass {

    /** Why a particle cannot be shown, or empty when it can. */
    @FunctionalInterface
    public interface ParticleChecker {
        Optional<String> problem(Identifier particle);
    }

    private ParticlePass() {
    }

    public static LoadSnapshot apply(LoadSnapshot snapshot, ParticleChecker checker) {
        DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
        for (ApparatusDefinition machine : snapshot.startupModels().machines().values()) {
            List<StateEffects.Emitter> emitters = machine.visual().effects().particles();
            for (int i = 0; i < emitters.size(); i++) {
                Identifier particle = emitters.get(i).particle();
                int index = i;
                checker.problem(particle).ifPresent(problem -> out.report(DiagnosticCodes.FA_RT_062,
                        machine.header().source().withFieldPath(JsonPointer.child(JsonPointer.child(JsonPointer.child("/visual", "particles"),
                                index), "particle")),
                        Map.of("particle", particle.toString(), "detail", problem)));
            }
        }
        if (out.diagnostics().isEmpty()) {
            return snapshot;
        }
        return FoundryPackLoader.withFindings(snapshot, snapshot.pass(), out.diagnostics(), Set.of());
    }
}
