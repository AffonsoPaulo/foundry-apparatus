package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AntiDupeAndArithmeticTest {

    @Test
    void negativeAmountsAreRejected() {
        EnergyResourceStorage energy = new EnergyResourceStorage("e", Direction.BOTH, 100);
        assertThrows(IllegalArgumentException.class, () -> energy.insert(-1, false));
        assertThrows(IllegalArgumentException.class, () -> energy.extract(-5, true));
        assertThrows(IllegalArgumentException.class, () -> FluidUnits.fromMillibuckets(-1));
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 1, OptionalLong.empty(), v -> true, false);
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
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 1, OptionalLong.of(10), v -> true, false);
        items.setMutationListener(events::incrementAndGet);
        assertEquals(10, items.insert(ItemVariant.of("minecraft:stone"), 64, true));
        assertTrue(items.isEmpty());
        assertEquals(0, events.get());
    }

    @Test
    void fixedSlotsHoldOneItemEachAndKeepTheirPositions() {
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 2, OptionalLong.empty(), v -> true, false);
        assertEquals(40, items.insert(ItemVariant.of("minecraft:stone"), 40, false));
        assertEquals(30, items.insert(ItemVariant.of("minecraft:dirt"), 30, false));
        assertEquals(0, items.insert(ItemVariant.of("minecraft:sand"), 1, false)); // no free slot
        assertEquals(24, items.insert(ItemVariant.of("minecraft:stone"), 30, false)); // tops up its own slot to a stack
        assertEquals(94, items.totalCount());
        assertEquals(2, items.slotCount());
        items.extract(ItemVariant.of("minecraft:stone")::equals, 64, false);
        assertTrue(items.slot(0).isEmpty(), "the emptied slot stays empty");
        assertEquals("minecraft:dirt", items.slot(1).orElseThrow().variant().id().toString(), "items never move between slots");
        // Without a slot_limit a slot holds one stack of its own item.
        assertEquals(16, items.insertIntoSlot(0, ItemVariant.of("minecraft:ender_pearl", 16), 64, false));
    }

    @Test
    void slotLimitGoesFarBeyondStackSizes() {
        // Recipes may need tens of thousands of one item: a slot_limit lets one slot hold them.
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 2, OptionalLong.of(100_000), v -> true, false);
        ItemVariant pearl = ItemVariant.of("minecraft:ender_pearl", 16);
        assertEquals(100_000, items.insert(pearl, 100_000, false));
        assertEquals(50_000, items.insert(pearl, 50_000, false), "the second slot takes the rest");
        assertEquals(150_000, items.count(pearl::equals));
        // Automation and the cursor never receive more than one stack per extraction.
        assertEquals(16, items.extractFromSlot(0, 64, false).orElseThrow().count());
        assertEquals(149_984, items.totalCount());
        assertEquals(0, items.insertIntoSlot(1, ItemVariant.of("minecraft:stone"), 10, false), "a slot holds a single item");
        assertTrue(items.setSlot(1, java.util.Optional.of(new ItemStackValue(ItemVariant.of("minecraft:stone"), 10)), false));
        assertFalse(items.setSlot(0, java.util.Optional.of(new ItemStackValue(pearl, 100_001)), true), "above the slot limit");
        // Contents stored before a filter change can still be taken out (the slot is written back with fewer).
        ItemResourceStorage filtered = new ItemResourceStorage("f", Direction.BOTH, 1, OptionalLong.empty(), v -> false, false);
        filtered.loadPayload(java.util.Map.of("items", java.util.List.of(java.util.Map.of("variant", ItemVariant.of("minecraft:dirt"), "count", 10L))));
        assertTrue(filtered.setSlot(0, java.util.Optional.of(new ItemStackValue(ItemVariant.of("minecraft:dirt"), 4)), false));
        assertEquals(4, filtered.totalCount());
        assertFalse(filtered.setSlot(0, java.util.Optional.of(new ItemStackValue(ItemVariant.of("minecraft:dirt"), 5)), false), "but not refilled");
    }

    @Test
    void extractionCannotTakeMoreThanStored() {
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 1, OptionalLong.empty(), v -> true, false);
        items.insert(ItemVariant.of("minecraft:stone"), 5, false);
        List<ItemStackValue> taken = items.extract(v -> true, 100, false);
        assertEquals(5, taken.stream().mapToLong(ItemStackValue::count).sum());
        assertTrue(items.isEmpty());
        assertTrue(items.extractFromSlot(0, 1, false).isEmpty());
    }

    @Test
    void nestedApparatusItemsAreRejectedInItemApparatusStorages() {
        ItemVariant backpack = new ItemVariant(dev.affonso.foundryapparatus.core.api.Identifier.parse("example:portable_charger"), "", 1, true);
        ItemResourceStorage itemApparatusStorage = new ItemResourceStorage("i", Direction.BOTH, 1, OptionalLong.empty(), v -> true, true);
        ItemResourceStorage blockStorage = new ItemResourceStorage("i", Direction.BOTH, 1, OptionalLong.empty(), v -> true, false);
        assertEquals(0, itemApparatusStorage.insert(backpack, 1, false));
        assertEquals(1, blockStorage.insert(backpack, 1, false));
    }

    @Test
    void differentComponentsDoNotStack() {
        ItemResourceStorage items = new ItemResourceStorage("i", Direction.BOTH, 2, OptionalLong.empty(), v -> true, false);
        ItemVariant plain = ItemVariant.of("minecraft:diamond_sword", 1);
        ItemVariant named = new ItemVariant(plain.id(), "{custom_name:'\"Excalibur\"'}", 1, false);
        items.insert(plain, 1, false);
        items.insert(named, 1, false);
        assertEquals(1, items.count(v -> v.equals(named)));
        assertEquals(2, items.totalCount());
    }
}
