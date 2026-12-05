package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.api.v1.MachineActions;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.variables.ButtonOperation;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;

/**
 * What addon logic sees of a running machine ({@link MachineActions}): its variables, state and storage amounts, and the two
 * changes it may make. Read-only machines (protected saves) refuse every change.
 */
public final class InstanceMachineView implements MachineActions {

    private final ApparatusInstance machine;
    private final Consumer<String> events;

    /**
     * @param machine the running machine
     * @param events fires the machine's {@code custom_event} trigger; a no-op where no logic runs (recipe conditions)
     */
    public InstanceMachineView(ApparatusInstance machine, Consumer<String> events) {
        this.machine = machine;
        this.events = events;
    }

    @Override
    public OptionalDouble variable(String name) {
        return machine.variables().value(name).map(v -> v instanceof Number n ? OptionalDouble.of(n.doubleValue())
                : v instanceof Boolean b ? OptionalDouble.of(b ? 1 : 0) : OptionalDouble.empty()).orElse(OptionalDouble.empty());
    }

    @Override
    public Optional<String> machineState() {
        return Optional.of(machine.state().name().toLowerCase(Locale.ROOT));
    }

    @Override
    public Optional<Boolean> formed() {
        return Optional.of(machine.isFormed());
    }

    @Override
    public OptionalDouble resourceAmount(String storageId) {
        return machine.storage(storageId).map(InstanceMachineView::amount).orElse(OptionalDouble.empty());
    }

    @Override
    public boolean setVariable(String name, double value) {
        if (!(machine.variables().value(name).orElse(null) instanceof Number) || !Double.isFinite(value)) {
            return false;
        }
        return new ButtonOperation("", ButtonOperation.Kind.SET, name, 0, false, value, 0).apply(machine);
    }

    @Override
    public void emitEvent(String event) {
        if (event != null && !event.isBlank() && !machine.isReadOnlyProtected()) {
            events.accept(event);
        }
    }

    /** A storage's amount in authoring units (items, mB, FE, experience points, redstone level, addon units). */
    public static OptionalDouble amount(ResourceStorage s) {
        return switch (s) {
            case ItemResourceStorage i -> OptionalDouble.of(i.totalCount());
            case FluidResourceStorage f -> OptionalDouble.of(FluidUnits.toMillibucketsFloor(f.droplets()));
            case EnergyResourceStorage e -> OptionalDouble.of(e.stored());
            case XpResourceStorage x -> OptionalDouble.of(x.points());
            case RedstoneResourceStorage r -> OptionalDouble.of(Math.max(r.receivedPower(), r.emittedPower()));
            case dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage x -> OptionalDouble.of(x.amount());
        };
    }
}
