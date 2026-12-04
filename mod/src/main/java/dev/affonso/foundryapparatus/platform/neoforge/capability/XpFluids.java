package dev.affonso.foundryapparatus.platform.neoforge.capability;

import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.model.XpFluidSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * Which fluids an experience storage takes and gives, and at what rate. Resolved from the definition and the loaded tags on
 * every call, so client and server agree and a {@code /reload} that changes {@code c:experience} applies at once.
 */
public final class XpFluids {

    private XpFluids() {
    }

    /** Whether pipes may fill the storage with this fluid. */
    public static boolean accepts(XpFluidSpec spec, Fluid fluid) {
        if (!spec.exposed() || fluid == Fluids.EMPTY) {
            return false;
        }
        if (output(spec).filter(fluid::isSame).isPresent()) {
            return true;
        }
        for (ResourceRef ref : spec.accept()) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ref.id().namespace(), ref.id().path());
            if (ref.tag() ? fluid.builtInRegistryHolder().is(TagKey.create(Registries.FLUID, id))
                    : BuiltInRegistries.FLUID.getKey(fluid).equals(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The fluid drained from the storage: the declared {@code output}, else the first source fluid of the accepted ids and
     * tags, by id (deterministic on every platform). Empty when no such fluid is installed.
     */
    public static Optional<Fluid> output(XpFluidSpec spec) {
        if (!spec.exposed()) {
            return Optional.empty();
        }
        if (spec.output().isPresent()) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(spec.output().get().namespace(), spec.output().get().path());
            return BuiltInRegistries.FLUID.getOptional(id).filter(f -> f != Fluids.EMPTY);
        }
        List<Fluid> candidates = new ArrayList<>();
        for (ResourceRef ref : spec.accept()) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ref.id().namespace(), ref.id().path());
            if (ref.tag()) {
                BuiltInRegistries.FLUID.getTag(TagKey.create(Registries.FLUID, id))
                        .ifPresent(set -> set.stream().map(Holder::value).forEach(candidates::add));
            } else {
                BuiltInRegistries.FLUID.getOptional(id).ifPresent(candidates::add);
            }
        }
        return candidates.stream().filter(f -> f != Fluids.EMPTY && f.isSource(f.defaultFluidState()))
                .min(Comparator.comparing(f -> BuiltInRegistries.FLUID.getKey(f).toString()));
    }

    /**
     * After the server loads tags (start and {@code /reload}): reports {@code FA-RT-012} for each experience storage pipes can
     * see while no fluid is installed for it, so the pack author knows why pipes find nothing there.
     */
    public static void reportUnresolved() {
        dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().ifPresent(active -> {
            var out = new dev.affonso.foundryapparatus.core.validation.DiagnosticCollector(
                    dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog.bundled());
            for (var machine : active.snapshot().startupModels().machines().values()) {
                for (var spec : machine.storages()) {
                    if (spec.resourceType().equals(dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor.XP)
                            && spec.xpFluid().exposed() && output(spec.xpFluid()).isEmpty()) {
                        out.report(dev.affonso.foundryapparatus.core.validation.DiagnosticCodes.FA_RT_012, machine.header().source(),
                                java.util.Map.of("storage", spec.id()));
                    }
                }
            }
            out.diagnostics().forEach(d -> dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.runtimeDiagnostics()
                    .report(d, Optional.empty()));
        });
    }

    /** Millibuckets per point for this fluid. */
    public static int rate(XpFluidSpec spec, Fluid fluid) {
        ResourceLocation id = BuiltInRegistries.FLUID.getKey(fluid);
        return spec.rate(dev.affonso.foundryapparatus.core.api.Identifier.of(id.getNamespace(), id.getPath()));
    }
}
