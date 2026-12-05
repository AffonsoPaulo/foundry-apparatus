package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import dev.affonso.foundryapparatus.core.runtime.port.ComponentMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.TagLookup;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Creates runtime storages from validated storage specs, converting JSON units to internal units (fluid mB → droplets).
 * Storages of resource types without a native implementation (optional mods, spec 004) yield empty; their saved contents
 * are preserved by the envelope migrator (FA-RT-003).
 */
public final class StorageFactory {

    private final TagLookup tags;
    private final ComponentMatcher components;

    public StorageFactory(TagLookup tags, ComponentMatcher components) {
        this.tags = tags;
        this.components = components;
    }

    /**
     * @param itemApparatus whether the host is an item apparatus (nested apparatus items are then forbidden and redstone
     *     storages are not applicable, FA-RT-009)
     */
    public Optional<ResourceStorage> create(StorageSlotSpec spec, boolean itemApparatus) {
        if (spec.resourceType().equals(ResourceTypeDescriptor.ITEM)) {
            ItemResourceStorage items = new ItemResourceStorage(spec.id(), spec.direction(), Math.max(1, spec.slots()), spec.slotLimit(),
                    itemFilter(spec.filter()), itemApparatus);
            items.gridWidth(spec.gridWidth());
            return Optional.of(items);
        }
        if (spec.resourceType().equals(ResourceTypeDescriptor.FLUID)) {
            return Optional.of(new FluidResourceStorage(spec.id(), spec.direction(), FluidUnits.fromMillibuckets(spec.capacity()),
                    fluidFilter(spec.filter())));
        }
        if (spec.resourceType().equals(ResourceTypeDescriptor.ENERGY)) {
            return Optional.of(new EnergyResourceStorage(spec.id(), spec.direction(), spec.capacity()));
        }
        if (spec.resourceType().equals(ResourceTypeDescriptor.XP)) {
            return Optional.of(new XpResourceStorage(spec.id(), spec.direction(), spec.capacity(), spec.xpFluid()));
        }
        if (spec.resourceType().equals(ResourceTypeDescriptor.REDSTONE) && !itemApparatus) {
            return Optional.of(new RedstoneResourceStorage(spec.id(), spec.direction()));
        }
        return addonStorage(spec);
    }

    /**
     * A storage of an addon resource type (spec 004 T005c), built by the addon's factory. Empty when the type is unknown or
     * the factory fails ({@code FA-API-009}): the machine then keeps any saved contents in {@code preserved_storages}.
     */
    private static Optional<ResourceStorage> addonStorage(StorageSlotSpec spec) {
        var type = dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.resourceType(spec.resourceType());
        if (type.isEmpty()) {
            return Optional.empty();
        }
        String direction = switch (spec.direction()) {
            case IN -> "in";
            case OUT -> "out";
            case BOTH -> "both";
        };
        try {
            var made = type.get().factory().create(new dev.affonso.foundryapparatus.api.v1.StorageRequest(spec.id(), spec.capacity(), direction));
            if (made == null) {
                throw new IllegalStateException("the factory returned no storage");
            }
            return Optional.of(new ExtensionResourceStorage(spec.id(), spec.resourceType(), spec.direction(), type.get().owner(), made,
                    type.get().codec()));
        } catch (Exception | LinkageError e) {
            dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.defaultFaultSink().accept(
                    new dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.Fault(type.get().owner(), spec.resourceType(),
                            "creating storage '" + spec.id() + "': " + e.getClass().getSimpleName()
                                    + (e.getMessage() == null ? "" : ": " + e.getMessage())));
            return Optional.empty();
        }
    }

    /** Whether an item matches a reference: id or tag, plus its declared data components. */
    public boolean matches(ItemVariant variant, ResourceRef ref) {
        boolean base = ref.tag() ? tags.itemHasTag(variant.id(), ref.id()) : variant.id().equals(ref.id());
        return base && components.matches(variant, ref.components());
    }

    /** Whether a fluid matches a reference: id or tag, plus its declared data components. */
    public boolean matches(FluidVariant variant, ResourceRef ref) {
        boolean base = ref.tag() ? tags.fluidHasTag(variant.id(), ref.id()) : variant.id().equals(ref.id());
        return base && components.matches(variant, ref.components());
    }

    private Predicate<ItemVariant> itemFilter(List<ResourceRef> filter) {
        return filter.isEmpty() ? v -> true : v -> filter.stream().anyMatch(ref -> matches(v, ref));
    }

    private Predicate<FluidVariant> fluidFilter(List<ResourceRef> filter) {
        return filter.isEmpty() ? v -> true : v -> filter.stream().anyMatch(ref -> matches(v, ref));
    }
}
