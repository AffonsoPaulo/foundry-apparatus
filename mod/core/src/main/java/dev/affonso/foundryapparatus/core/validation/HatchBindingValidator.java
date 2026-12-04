package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.HatchSpec;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Checks every hatch used in a multiblock {@code key} against the storages of that machine (hatches delegate to a
 * machine storage, ADR 0010). Unknown storage, incompatible resource type, or an omitted {@code storage} while the
 * machine has zero or several compatible storages → {@code FA-REF-003}, reported at the machine's key entry.
 */
public final class HatchBindingValidator {

    private final DiagnosticCollector out;

    public HatchBindingValidator(DiagnosticCollector out) {
        this.out = out;
    }

    /**
     * @return ids of machines with at least one invalid binding
     */
    public List<Identifier> validate(Collection<ApparatusDefinition> machines, Collection<AuxiliaryBlockDefinition> blocks) {
        Map<Identifier, HatchSpec> hatches = new TreeMap<>();
        for (AuxiliaryBlockDefinition b : blocks) {
            b.hatch().ifPresent(h -> hatches.put(b.header().id(), h));
        }
        List<Identifier> invalid = new java.util.ArrayList<>();
        for (ApparatusDefinition machine : machines) {
            if (!(machine.carrier() instanceof MultiblockCarrier multiblock)) {
                continue;
            }
            boolean ok = true;
            for (Map.Entry<Character, PatternKeyEntry> entry : multiblock.pattern().key().entrySet()) {
                Optional<Identifier> block = entry.getValue().block();
                if (block.isEmpty() || !hatches.containsKey(block.get())) {
                    continue;
                }
                HatchSpec hatch = hatches.get(block.get());
                Optional<String> problem = check(machine, hatch);
                if (problem.isPresent()) {
                    ok = false;
                    out.report(DiagnosticCodes.FA_REF_003, entry.getValue().span(), Map.of(
                            "hatch", block.get(), "detail", problem.get(), "machine", machine.id(),
                            "resourceType", hatch.resourceType()));
                }
            }
            if (!ok) {
                invalid.add(machine.id());
            }
        }
        return invalid;
    }

    private static Optional<String> check(ApparatusDefinition machine, HatchSpec hatch) {
        if (hatch.storage().isPresent()) {
            Optional<StorageSlotSpec> storage = machine.storage(hatch.storage().get());
            if (storage.isEmpty()) {
                return Optional.of("machine '" + machine.id() + "' has no storage '" + hatch.storage().get() + "'");
            }
            if (!storage.get().resourceType().equals(hatch.resourceType())) {
                return Optional.of("storage '" + hatch.storage().get() + "' holds " + storage.get().resourceType()
                        + ", not " + hatch.resourceType());
            }
            if (!storage.get().automation().exposed()) {
                return Optional.of("storage '" + hatch.storage().get() + "' is internal (\"exposed\": false): no hatch reaches it");
            }
            return Optional.empty();
        }
        long compatible = machine.storages().stream().filter(s -> s.resourceType().equals(hatch.resourceType())).count();
        if (compatible == 0) {
            return Optional.of("machine '" + machine.id() + "' has no " + hatch.resourceType() + " storage");
        }
        if (compatible > 1) {
            return Optional.of("'storage' is omitted but machine '" + machine.id() + "' has " + compatible
                    + " compatible storages");
        }
        StorageSlotSpec only = machine.storages().stream().filter(st -> st.resourceType().equals(hatch.resourceType())).findFirst().orElseThrow();
        if (!only.automation().exposed()) {
            return Optional.of("storage '" + only.id() + "' is internal (\"exposed\": false): no hatch reaches it");
        }
        return Optional.empty();
    }
}
