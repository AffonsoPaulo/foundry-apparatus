package dev.affonso.foundryapparatus.core.runtime.lifecycle;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.StateEffects;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Validation pass 2, game side: every particle a machine gives off ({@code visual.particles}, {@code visual.transitions}) must be one the game knows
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
            for (StateEffects.Emitter emitter : machine.visual().effects().particles()) {
                if (emitter.particle().toString().equals("minecraft:dust")) {
                    continue; // dust is drawn with its own colour and size (spec 003 T023), in bursts too (T023b)
                }
                checker.problem(emitter.particle()).ifPresent(problem -> out.report(DiagnosticCodes.FA_RT_062, emitter.particleSpan(),
                        Map.of("particle", emitter.particle().toString(), "detail", problem)));
            }
            for (StateEffects.Transition t : machine.visual().effects().transitions()) {
                t.particle().filter(id -> !id.toString().equals("minecraft:dust")).flatMap(checker::problem).ifPresent(problem -> out.report(DiagnosticCodes.FA_RT_062, t.particleSpan(),
                        Map.of("particle", t.particle().get().toString(), "detail", problem)));
            }
        }
        if (out.diagnostics().isEmpty()) {
            return snapshot;
        }
        return FoundryPackLoader.withFindings(snapshot, snapshot.pass(), out.diagnostics(), Set.of());
    }
}
