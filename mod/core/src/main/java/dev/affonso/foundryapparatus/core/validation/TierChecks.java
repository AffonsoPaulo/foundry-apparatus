package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.TierUpgradeSpec;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Cross-definition checks of tier upgrades (FR-047): every {@code tier.next} is a single-block machine of the pack, the
 * chains have no cycle, and every tier upgrade item names machines it can actually upgrade.
 */
public final class TierChecks {

    private TierChecks() {
    }

    /** Where a tier upgrade item turns {@code from}: its target, else {@code from}'s {@code tier.next}. */
    public static Optional<Identifier> resultOf(TierUpgradeSpec spec, Identifier from, Map<Identifier, ApparatusDefinition> machines) {
        if (spec.target().isPresent()) {
            return spec.target();
        }
        ApparatusDefinition machine = machines.get(from);
        return machine == null ? Optional.empty() : machine.upgrades().tierNext();
    }

    /**
     * Whether a tier upgrade item may be used on {@code from}: listed in {@code applies_to}, and turning it into a
     * different machine reachable through its {@code tier.next} chain (one step, or more when the item names a target).
     */
    public static Optional<Identifier> appliesTo(TierUpgradeSpec spec, Identifier from, Map<Identifier, ApparatusDefinition> machines) {
        if (!spec.appliesTo().contains(from)) {
            return Optional.empty();
        }
        Optional<Identifier> result = resultOf(spec, from, machines);
        if (result.isEmpty() || result.get().equals(from) || !chain(from, machines).contains(result.get())) {
            return Optional.empty();
        }
        return result;
    }

    /** The machines reached from {@code from} by following {@code tier.next}, in order (stops at a cycle). */
    static List<Identifier> chain(Identifier from, Map<Identifier, ApparatusDefinition> machines) {
        Set<Identifier> seen = new LinkedHashSet<>();
        seen.add(from);
        List<Identifier> out = new ArrayList<>();
        Optional<Identifier> next = Optional.ofNullable(machines.get(from)).flatMap(m -> m.upgrades().tierNext());
        while (next.isPresent() && seen.add(next.get())) {
            out.add(next.get());
            next = Optional.ofNullable(machines.get(next.get())).flatMap(m -> m.upgrades().tierNext());
        }
        return out;
    }

    public static void check(Map<Identifier, ApparatusDefinition> machines, Map<Identifier, AuxiliaryItemDefinition> items,
            DiagnosticCollector out) {
        for (ApparatusDefinition machine : machines.values()) {
            Optional<Identifier> next = machine.upgrades().tierNext();
            if (next.isEmpty()) {
                continue;
            }
            ApparatusDefinition target = machines.get(next.get());
            if (target == null || !(target.carrier() instanceof SingleBlockCarrier)) {
                out.report(DiagnosticCodes.FA_REF_001, machine.header().source(), Map.of("kind", "single-block machine of this pack (tier.next)",
                        "value", next.get()));
                continue;
            }
            // a cycle: following tier.next comes back to this machine
            List<Identifier> path = new ArrayList<>();
            path.add(machine.header().id());
            Optional<Identifier> step = next;
            Set<Identifier> seen = new LinkedHashSet<>(path);
            while (step.isPresent() && seen.add(step.get())) {
                path.add(step.get());
                step = Optional.ofNullable(machines.get(step.get())).flatMap(m -> m.upgrades().tierNext());
            }
            if (step.isPresent() && step.get().equals(machine.header().id())) {
                path.add(step.get());
                out.report(DiagnosticCodes.FA_SCH_008, machine.header().source(), Map.of("cycle", String.join(" -> ",
                        path.stream().map(Identifier::toString).toList())));
            }
        }
        for (AuxiliaryItemDefinition item : items.values()) {
            if (item.tierUpgrade().isEmpty()) {
                continue;
            }
            TierUpgradeSpec spec = item.tierUpgrade().get();
            if (spec.target().isPresent() && !machines.containsKey(spec.target().get())) {
                out.report(DiagnosticCodes.FA_REF_001, spec.span(), Map.of("kind", "machine of this pack (target)", "value", spec.target().get()));
                continue;
            }
            for (Identifier from : spec.appliesTo()) {
                ApparatusDefinition source = machines.get(from);
                if (source == null || !(source.carrier() instanceof SingleBlockCarrier)) {
                    out.report(DiagnosticCodes.FA_REF_001, spec.span(), Map.of("kind", "single-block machine of this pack (applies_to)", "value", from));
                } else if (appliesTo(spec, from, machines).isEmpty()) {
                    // listed, but there is no tier to turn it into: the item would never work on it
                    out.report(DiagnosticCodes.FA_REF_001, spec.span(), Map.of("kind", spec.target().isPresent()
                            ? "machine whose tier.next chain reaches " + spec.target().get() : "machine with a tier.next", "value", from));
                }
            }
        }
    }
}
