package dev.affonso.foundryapparatus.core.integration;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupportAccess.create;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupportAccess.withExtraStorage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.api.v1.ResourceStorageFactory;
import dev.affonso.foundryapparatus.api.v1.ResourceTypeDefinition;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.RuntimeEvent;
import dev.affonso.foundryapparatus.core.runtime.persistence.VersionedSaveEnvelope.PreservedStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Spec 004 T005c/T007: storages of addon resource types are created by the addon, saved through its codec, and their
 * contents survive the addon going missing or its codec failing: kept verbatim in {@code preserved_storages}, saved again
 * unchanged, and restored when the type comes back.
 */
class PreservedStoragesRoundTripTest {

    static final Identifier MANA = Identifier.of("manamod", "mana");
    private static final int DATA_VERSION = 3955;

    /** A single-substance-per-storage mana tank; {@code failDecode} makes its codec refuse every save. */
    static class ManaStorage implements ExtensionStorage {
        final long capacity;
        Optional<Identifier> substance = Optional.empty();
        long amount;

        ManaStorage(long capacity) {
            this.capacity = capacity;
        }

        @Override
        public long amount() {
            return amount;
        }

        @Override
        public long capacity() {
            return capacity;
        }

        @Override
        public Optional<Identifier> substance() {
            return amount == 0 ? Optional.empty() : substance;
        }

        @Override
        public long insert(Optional<Identifier> kind, long n, boolean simulate) {
            if (amount > 0 && !kind.equals(substance)) {
                return 0;
            }
            long done = Math.min(n, capacity - amount);
            if (!simulate && done > 0) {
                amount += done;
                substance = kind;
            }
            return done;
        }

        @Override
        public long extract(long n, boolean simulate) {
            long done = Math.min(n, amount);
            if (!simulate) {
                amount -= done;
            }
            return done;
        }
    }

    static ExtensionProvider manaMod(boolean failDecode) {
        ResourceCodec codec = new ResourceCodec() {
            @Override
            public int version() {
                return 2;
            }

            @Override
            public Map<String, Object> encode(ExtensionStorage storage) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("kind", storage.substance().map(Identifier::toString).orElse(""));
                m.put("amount", storage.amount());
                return m;
            }

            @Override
            public boolean decode(ExtensionStorage target, Map<String, Object> contents, int version) {
                if (failDecode || version != 2 || !(contents.get("amount") instanceof Number n) || !(contents.get("kind") instanceof String k)) {
                    return false;
                }
                return target.insert(k.isEmpty() ? Optional.empty() : Optional.of(Identifier.parse(k)), n.longValue(), false) == n.longValue();
            }
        };
        ResourceStorageFactory factory = request -> new ManaStorage(request.capacity());
        ResourceTypeDescriptor descriptor = new ResourceTypeDescriptor(MANA, "mana", false, true, List.of(), false, "manamod");
        ResourceTypeDefinition definition = new ResourceTypeDefinition() {
            @Override
            public Identifier id() {
                return MANA;
            }

            @Override
            public ResourceTypeDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public Optional<ResourceStorageFactory> storageFactory() {
                return Optional.of(factory);
            }

            @Override
            public Optional<ResourceCodec> codec() {
                return Optional.of(codec);
            }
        };
        return ExtensionRegistryGovernanceTest.addon("manamod", r -> r.registerResourceType(definition));
    }

    private static void install(boolean modPresent, boolean failDecode) {
        List<ExtensionProvider> providers = new ArrayList<>(List.of(BuiltInFoundryExtension.provider()));
        if (modPresent) {
            providers.add(manaMod(failDecode));
        }
        ExtensionDispatch.install(ExtensionRegistry.freeze(providers));
    }

    @AfterEach
    void reset() {
        ExtensionDispatch.reset();
    }

    private static ApparatusInstance furnaceWithMana() {
        return create(withExtraStorage("example:electric_furnace", "mana", MANA, 1000));
    }

    @Test
    void theAddonBuildsTheStorageAndItsContentsRoundTrip() {
        install(true, false);
        ApparatusInstance a = furnaceWithMana();
        ExtensionResourceStorage mana = (ExtensionResourceStorage) a.storage("mana").orElseThrow();
        assertEquals(1000, mana.capacity());
        assertEquals(300, mana.insert(Optional.of(Identifier.of("manamod", "fire")), 300, false));
        Map<String, Object> tree = a.saveTree(DATA_VERSION);
        assertEquals(Map.of("addon_type", "manamod:mana", "codec_version", 2, "contents", Map.of("kind", "manamod:fire", "amount", 300L)),
                ((Map<?, ?>) tree.get("storages")).get("mana"));

        ApparatusInstance b = furnaceWithMana();
        assertTrue(b.loadTree(tree).isEmpty());
        ExtensionResourceStorage loaded = (ExtensionResourceStorage) b.storage("mana").orElseThrow();
        assertEquals(300, loaded.amount());
        assertEquals(Optional.of(Identifier.of("manamod", "fire")), loaded.substance());
        assertEquals(tree, b.saveTree(DATA_VERSION));
    }

    @Test
    void contentsOfAMissingTypeAreKeptVerbatimAndComeBack() {
        install(true, false);
        ApparatusInstance a = furnaceWithMana();
        ((ExtensionResourceStorage) a.storage("mana").orElseThrow()).insert(Optional.of(Identifier.of("manamod", "fire")), 250, false);
        Map<String, Object> tree = a.saveTree(DATA_VERSION);
        Object savedMana = ((Map<?, ?>) tree.get("storages")).get("mana");

        install(false, false); // the addon was removed
        ApparatusInstance b = furnaceWithMana();
        assertTrue(b.storage("mana").isEmpty());
        List<RuntimeEvent> events = b.loadTree(tree);
        assertEquals(List.of("FA-RT-003"), events.stream().map(RuntimeEvent::code).toList());
        PreservedStorage kept = b.preservedStorages().get("mana");
        assertEquals(new PreservedStorage(MANA, "type_unavailable", (Map<String, Object>) savedMana), kept);
        Map<String, Object> resaved = b.saveTree(DATA_VERSION);
        ApparatusInstance c = furnaceWithMana();
        c.loadTree(resaved); // saved again without the addon: still there, unchanged
        assertEquals(kept, c.preservedStorages().get("mana"));

        install(true, false); // the addon is back
        ApparatusInstance d = furnaceWithMana();
        d.loadTree(c.saveTree(DATA_VERSION));
        assertTrue(d.preservedStorages().isEmpty());
        assertEquals(250, ((ExtensionResourceStorage) d.storage("mana").orElseThrow()).amount());
    }

    /**
     * The save budget ({@code maxItemStateBytes}, {@code FA-RT-005}): preserved contents over it give up their items,
     * largest first, until the rest fits; what can't drop as items (an addon's mana here) always stays.
     */
    @Test
    void preservedContentsOverTheBudgetGiveUpTheirItemsAndKeepTheRest() {
        install(true, false);
        ApparatusInstance a = furnaceWithMana();
        ((ItemResourceStorage) a.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:raw_iron"), 40, false);
        ((ExtensionResourceStorage) a.storage("mana").orElseThrow()).insert(Optional.of(Identifier.of("manamod", "fire")), 250, false);
        Map<String, Object> tree = new LinkedHashMap<>(a.saveTree(DATA_VERSION));
        Map<String, Object> storages = new LinkedHashMap<>((Map<String, Object>) tree.get("storages"));
        storages.put("old_bin", storages.remove("input")); // a storage the definition no longer has
        tree.put("storages", storages);

        install(false, false); // and the addon is gone: two preserved entries, one with items
        ApparatusInstance b = furnaceWithMana();
        b.loadTree(tree);
        assertEquals(java.util.Set.of("old_bin", "mana"), b.preservedStorages().keySet());
        assertTrue(b.needsPreservedBudgetCheck());
        java.util.function.ToIntFunction<Map<String, Object>> size = payload -> payload.containsKey("slots") || payload.containsKey("items") ? 1000 : 50;

        assertTrue(b.trimPreservedItems(size, 2000).isEmpty(), "within budget: nothing taken");
        assertFalse(b.needsPreservedBudgetCheck(), "checked once per built machine");
        assertEquals(2, b.preservedStorages().size());

        ApparatusInstance c = furnaceWithMana();
        c.loadTree(tree);
        var taken = c.trimPreservedItems(size, 500);
        assertEquals(List.of(new ItemStackValue(ItemVariant.of("minecraft:raw_iron"), 40)), taken);
        assertEquals(java.util.Set.of("mana"), c.preservedStorages().keySet(), "the mana can't drop, so it stays");
        assertTrue(c.trimPreservedItems(size, 0).isEmpty(), "nothing more to drop, even over the budget");
        Map<String, Object> resaved = c.saveTree(DATA_VERSION);
        ApparatusInstance d = furnaceWithMana();
        d.loadTree(resaved);
        assertEquals(java.util.Set.of("mana"), d.preservedStorages().keySet(), "the dropped items are gone from the save");
        assertTrue(d.needsPreservedBudgetCheck(), "every load is measured again");
        c.loadTree(tree);
        assertTrue(c.needsPreservedBudgetCheck(), "loading again into a checked machine re-arms the check");
    }

    /** An entry that isn't a readable item (its mod is gone, so it stays raw) keeps its whole storage: nothing is erased. */
    @Test
    void aStorageWithAnUnreadableItemIsNeverTrimmed() {
        install(true, false);
        ApparatusInstance a = furnaceWithMana();
        Map<String, Object> tree = new LinkedHashMap<>(a.saveTree(DATA_VERSION));
        Map<String, Object> storages = new LinkedHashMap<>((Map<String, Object>) tree.getOrDefault("storages", Map.of()));
        storages.put("old_bin", Map.of("slots", List.of(
                Map.of("slot", 0L, "variant", ItemVariant.of("minecraft:raw_iron"), "count", 5L),
                Map.of("slot", 1L, "variant", Map.of("id", "gonemod:gem"), "count", 2L))));
        tree.put("storages", storages);
        ApparatusInstance b = furnaceWithMana();
        b.loadTree(tree);
        Map<String, Object> before = b.preservedStorages().get("old_bin").payload();
        assertTrue(b.trimPreservedItems(payload -> 1000, 0).isEmpty(), "nothing taken");
        assertEquals(before, b.preservedStorages().get("old_bin").payload(), "and nothing erased");
    }

    @Test
    void contentsTheCodecCannotReadAreKeptUnderTheirOwnReason() {
        install(true, false);
        ApparatusInstance a = furnaceWithMana();
        ((ExtensionResourceStorage) a.storage("mana").orElseThrow()).insert(Optional.empty(), 40, false);
        Map<String, Object> tree = a.saveTree(DATA_VERSION);

        install(true, true); // a codec update that can't read the old format
        ApparatusInstance b = furnaceWithMana();
        List<RuntimeEvent> events = b.loadTree(tree);
        assertEquals(List.of("FA-RT-003"), events.stream().map(RuntimeEvent::code).toList());
        assertEquals(ApparatusInstance.UNREADABLE, b.preservedStorages().get("mana").reason());
        assertTrue(b.storage("mana").orElseThrow().isEmpty());
        assertEquals(((Map<?, ?>) tree.get("storages")).get("mana"), b.preservedStorages().get("mana").payload());

        install(true, false); // fixed: the kept contents come back
        ApparatusInstance c = furnaceWithMana();
        c.loadTree(b.saveTree(DATA_VERSION));
        assertEquals(40, ((ExtensionResourceStorage) c.storage("mana").orElseThrow()).amount());
        assertFalse(c.preservedStorages().containsKey("mana"));
    }

    @Test
    void aStorageOfARemovedStorageKeepsItsAddonType() {
        install(true, false);
        ApparatusInstance a = furnaceWithMana();
        ((ExtensionResourceStorage) a.storage("mana").orElseThrow()).insert(Optional.empty(), 5, false);
        Map<String, Object> tree = a.saveTree(DATA_VERSION);
        ApparatusInstance b = create(dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupportAccess.machine("example:electric_furnace"));
        b.loadTree(tree); // the pack removed the storage
        assertEquals(MANA, b.preservedStorages().get("mana").type());
        assertEquals("removed", b.preservedStorages().get("mana").reason());
    }

    @Test
    void aThrowingAddonStorageIsContained() {
        List<ExtensionDispatch.Fault> faults = new ArrayList<>();
        install(true, false);
        ExtensionDispatch.defaultFaultSink(faults::add);
        ExtensionResourceStorage broken = new ExtensionResourceStorage("mana", MANA,
                dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.BOTH, "manamod", new ManaStorage(10) {
                    @Override
                    public long insert(Optional<Identifier> kind, long n, boolean simulate) {
                        throw new IllegalStateException("boom");
                    }

                    @Override
                    public long extract(long n, boolean simulate) {
                        return Long.MAX_VALUE; // a lying addon: never more than asked
                    }
                }, manaCodec());
        assertEquals(0, broken.insert(Optional.empty(), 5, false));
        assertEquals(3, broken.extract(3, true));
        assertEquals(1, faults.size());
        assertEquals("manamod", faults.get(0).owner());
    }

    private static ResourceCodec manaCodec() {
        return new ResourceCodec() {
            @Override
            public int version() {
                return 1;
            }

            @Override
            public Map<String, Object> encode(ExtensionStorage storage) {
                return Map.of();
            }

            @Override
            public boolean decode(ExtensionStorage target, Map<String, Object> contents, int version) {
                return true;
            }
        };
    }

    @Test
    void aCodecReturningValuesTheSaveCannotHoldKeepsTheLastGoodSave() {
        List<ExtensionDispatch.Fault> faults = new ArrayList<>();
        ExtensionDispatch.defaultFaultSink(faults::add);
        boolean[] broken = {false};
        ResourceCodec codec = new ResourceCodec() {
            @Override
            public int version() {
                return 1;
            }

            @Override
            public Map<String, Object> encode(ExtensionStorage storage) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("amount", broken[0] ? (Object) Optional.of(storage.amount()) : (Object) storage.amount());
                return m;
            }

            @Override
            public boolean decode(ExtensionStorage target, Map<String, Object> contents, int version) {
                return true;
            }
        };
        ExtensionResourceStorage s = new ExtensionResourceStorage("mana", MANA,
                dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.BOTH, "manamod", new ManaStorage(100), codec);
        s.insert(Optional.empty(), 10, false);
        Map<String, Object> good = s.toPayload();
        assertEquals(Map.of("amount", 10L), good.get("contents"));
        broken[0] = true;
        s.insert(Optional.empty(), 5, false);
        assertEquals(good, s.toPayload());
        assertEquals(1, faults.size());
        assertTrue(faults.get(0).detail().contains("java.util.Optional"), faults.get(0).detail());
    }

    @Test
    void contentsAreNotLoadedOnTopOfWhatTheAddonWouldNotGiveUp() {
        install(true, false);
        List<ExtensionDispatch.Fault> faults = new ArrayList<>();
        ExtensionDispatch.defaultFaultSink(faults::add);
        ManaStorage stubborn = new ManaStorage(100) {
            @Override
            public long extract(long n, boolean simulate) {
                return 0; // ignores the storage contract
            }
        };
        stubborn.insert(Optional.empty(), 30, false);
        ExtensionResourceStorage s = new ExtensionResourceStorage("mana", MANA,
                dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.IN, "manamod", stubborn, manaCodec());
        assertFalse(s.read(Map.of("addon_type", "manamod:mana", "codec_version", 1, "contents", Map.of())));
        assertEquals(30, s.amount());
        assertEquals(1, faults.size());
    }
}
