package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AntiDupeAndArithmeticTest {

    @Test
    void negativeAmountsAreRejected() {
        EnergyResourceStorage energy = new EnergyResourceStorage("e", Direction.BOTH, 100);
        assertThrows(IllegalArgumentException.class, () -> energy.insert(-1, false));
        assertThrows(IllegalArgumentException.class, () -> energy.extract(-5, true));
        assertThrows(IllegalArgumentException.class, () -> FluidUnits.fromMillibuckets(-1));
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 64, v -> true, false);
        assertThrows(IllegalArgumentException.class, () -> items.insert(ItemVariant.of("minecraft:stone"), -3, false));
    }

    @Test
    void hugeAmountsDoNotOverflow() {
        EnergyResourceStorage energy = new EnergyResourceStorage("e", Direction.BOTH, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, energy.insert(Long.MAX_VALUE, false));
        assertEquals(0, energy.insert(Long.MAX_VALUE, false));
        assertThrows(ArithmeticException.class, () -> FluidUnits.fromMillibuckets(Long.MAX_VALUE));
    }

    @Test
    void simulateNeverChangesAnything() {
        AtomicInteger events = new AtomicInteger();
        FluidResourceStorage tank = new FluidResourceStorage("t", Direction.BOTH, FluidUnits.DROPLETS_PER_BUCKET, v -> true);
        tank.setMutationListener(events::incrementAndGet);
        assertEquals(FluidUnits.DROPLETS_PER_BUCKET, tank.insert(FluidVariant.of("minecraft:water"), 999_999, true));
        assertTrue(tank.isEmpty());
        assertEquals(0, events.get());
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 10, v -> true, false);
        items.setMutationListener(events::incrementAndGet);
        assertEquals(10, items.insert(ItemVariant.of("minecraft:stone"), 64, true));
        assertTrue(items.isEmpty());
        assertEquals(0, events.get());
    }

    @Test
    void itemCapacityIsATotalCountAcrossMixedItems() {
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 64, v -> true, false);
        assertEquals(40, items.insert(ItemVariant.of("minecraft:stone"), 40, false));
        assertEquals(24, items.insert(ItemVariant.of("minecraft:dirt"), 30, false));
        assertEquals(64, items.totalCount());
        assertEquals(0, items.insert(ItemVariant.of("minecraft:sand"), 1, false));
        assertEquals(2, items.slotCount()); // one slot per stored item, no empty slot when full
        ItemResourceStorage single = new ItemResourceStorage("s", Direction.BOTH, 1, v -> true, false);
        assertEquals(1, single.slotCount());
    }

    @Test
    void countsGoFarBeyondStackSizes() {
        // Avaritia-like recipes need tens of thousands of one item.
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 100_000, v -> true, false);
        ItemVariant pearl = ItemVariant.of("minecraft:ender_pearl", 16);
        assertEquals(50_000, items.insert(pearl, 50_000, false));
        assertEquals(50_000, items.count(pearl::equals));
        assertEquals(50_000, items.extract(pearl::equals, 50_000, true).get(0).count());
        // Automation never receives more than one stack per extraction.
        assertEquals(16, items.extractFromSlot(0, 64, false).orElseThrow().count());
        assertEquals(49_984, items.totalCount());
        // Inserting through the empty slot works for new items; stored items use their own slot.
        assertEquals(10, items.insertIntoSlot(items.slotCount() - 1, ItemVariant.of("minecraft:stone"), 10, false));
        assertEquals(0, items.insertIntoSlot(items.slotCount() - 1, pearl, 1, false));
        assertEquals(1, items.insertIntoSlot(0, pearl, 1, false));
    }

    @Test
    void extractionCannotTakeMoreThanStored() {
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 64, v -> true, false);
        items.insert(ItemVariant.of("minecraft:stone"), 5, false);
        List<ItemStackValue> taken = items.extract(v -> true, 100, false);
        assertEquals(5, taken.stream().mapToLong(ItemStackValue::count).sum());
        assertTrue(items.isEmpty());
        assertTrue(items.extractFromSlot(0, 1, false).isEmpty());
    }

    @Test
    void nestedApparatusItemsAreRejectedInItemApparatusStorages() {
        ItemVariant backpack = new ItemVariant(dev.affonso.foundryapparatus.core.api.Identifier.parse("example:portable_charger"), "", 1, true);
        ItemResourceStorage itemApparatusStorage = new ItemResourceStorage("i", Direction.BOTH, 64, v -> true, true);
        ItemResourceStorage blockStorage = new ItemResourceStorage("i", Direction.BOTH, 64, v -> true, false);
        assertEquals(0, itemApparatusStorage.insert(backpack, 1, false));
        assertEquals(1, blockStorage.insert(backpack, 1, false));
    }

    @Test
    void differentComponentsDoNotStack() {
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 128, v -> true, false);
        ItemVariant plain = ItemVariant.of("minecraft:diamond_sword", 1);
        ItemVariant named = new ItemVariant(plain.id(), "{custom_name:'\"Excalibur\"'}", 1, false);
        items.insert(plain, 1, false);
        items.insert(named, 1, false);
        assertEquals(1, items.count(v -> v.equals(named)));
        assertEquals(2, items.totalCount());
    }
}
