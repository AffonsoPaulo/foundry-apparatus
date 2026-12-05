package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase gates of this build and carrier mismatches.
 *
 * <ul>
 *   <li>{@link #activeFeatures()}: phase-gate keys active in this build, passed to 001's {@code LoadEnvironment} so its
 *       loader emits {@code FA-COMPAT-006} for gated fields. This build activates {@code gui_panels},
 *       {@code widget_style}, {@code variable_widgets}, {@code recipe_variable_conditions} and {@code button_toggle}
 *       ({@code fire_trigger} buttons stay gated with logic), {@code logic_runtime} and {@code wall_sharing};
 *       {@code scaling}, {@code curio_trinket} and {@code animated_visuals} stay gated.</li>
 *   <li>{@link #detectCarrierMismatches}: {@code FA-RT-009} for declarations the carrier cannot use (redstone storages
 *       of item apparatus and redstone entries of recipes targeting them).</li>
 * </ul>
 */
public final class InactiveFeatureDetector {

    private InactiveFeatureDetector() {
    }

    /** Active phase-gate keys of this build ({@link LoadEnvironment#BUILD_FEATURES}). */
    public static Set<String> activeFeatures() {
        return LoadEnvironment.BUILD_FEATURES;
    }

    public static List<ValidationDiagnostic> detectCarrierMismatches(LoadSnapshot snapshot, DiagnosticCatalog catalog) {
        List<ValidationDiagnostic> out = new ArrayList<>();
        for (ApparatusDefinition machine : snapshot.startupModels().machines().values()) {
            if (!(machine.carrier() instanceof ItemCarrier)) {
                continue;
            }
            for (StorageSlotSpec s : machine.storages()) {
                if (s.resourceType().equals(ResourceTypeDescriptor.REDSTONE)) {
                    out.add(catalog.create(DiagnosticCodes.FA_RT_009, child(s.span(), "resource_type"),
                            Map.of("value", s.resourceType(), "carrier", "item")));
                }
            }
        }
        snapshot.reloadable().recipes().values().forEach(r -> {
            if (!(r instanceof MachineRecipe mr)) {
                return;
            }
            boolean targetsItem = mr.machines().stream().map(id -> snapshot.startupModels().machines().get(id))
                    .anyMatch(m -> m != null && m.carrier() instanceof ItemCarrier);
            if (!targetsItem) {
                return;
            }
            List<ResourceEntry> entries = new ArrayList<>(mr.inputs());
            entries.addAll(mr.allOutputEntries());
            for (ResourceEntry e : entries) {
                if (e.type().equals(ResourceTypeDescriptor.REDSTONE)) {
                    out.add(catalog.create(DiagnosticCodes.FA_RT_009, child(e.span(), "type"), Map.of("value", e.type(), "carrier", "item")));
                }
            }
        });
        return out;
    }

    private static SourceSpan child(SourceSpan span, String name) {
        return span.withFieldPath(JsonPointer.child(span.fieldPath(), name));
    }
}
