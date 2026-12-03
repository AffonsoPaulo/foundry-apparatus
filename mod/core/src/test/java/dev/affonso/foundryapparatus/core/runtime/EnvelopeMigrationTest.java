package dev.affonso.foundryapparatus.core.runtime;

import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.engine;
import static dev.affonso.foundryapparatus.core.runtime.RuntimeTestSupport.machine;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EnvelopeMigrationTest {

    private static final int DATA_VERSION = 3955;

    private static ApparatusInstance create(ApparatusDefinition def) {
        return engine().createInstance(def, 1, CarrierHostCallbacks.NONE, Optional.empty());
    }

    /** Same machine with different storages (startup change across a restart). */
    private static ApparatusDefinition withStorages(ApparatusDefinition def, List<StorageSlotSpec> storages) {
        return new ApparatusDefinition(def.header(), def.previousIds(), def.displayName(), def.carrier(), storages, def.onBreak(),
                def.variables(), def.guiRef(), def.inlineGui(), def.logic(), def.logicRefs(), def.visual(), def.upgrades(), def.startupFieldsDigest());
    }

    @Test
    void saveUsesExactKeysAndCompactsEmptySections() {
        ApparatusInstance furnace = create(machine("example:electric_furnace"));
        Map<String, Object> empty = furnace.saveTree(DATA_VERSION);
        assertEquals(List.of("envelope_version", "data_version", "definition_id"), new ArrayList<>(empty.keySet()));
        furnace.setOwnerUuid(Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000001")));
        ((ItemResourceStorage) furnace.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:raw_iron"), 3, false);
        ((EnergyResourceStorage) furnace.storage("energy").orElseThrow()).insert(500, false);
        Map<String, Object> tree = furnace.saveTree(DATA_VERSION);
        assertEquals(List.of("envelope_version", "data_version", "definition_id", "owner_uuid", "storages"), new ArrayList<>(tree.keySet()));
        assertEquals(1, tree.get("envelope_version"));
        assertEquals(DATA_VERSION, tree.get("data_version"));
        assertEquals("example:electric_furnace", tree.get("definition_id"));
        assertEquals(Map.of("fe", 500L), ((Map<?, ?>) tree.get("storages")).get("energy"));
    }

    @Test
    void roundTripRestoresContentsAndActiveRecipe() {
        ApparatusRuntimeEngine engine = engine();
        ApparatusInstance a = engine.createInstance(machine("example:electric_furnace"), 1, CarrierHostCallbacks.NONE, Optional.empty());
        ((ItemResourceStorage) a.storage("input").orElseThrow()).insert(ItemVariant.of("minecraft:raw_iron"), 2, false);
        ((EnergyResourceStorage) a.storage("energy").orElseThrow()).insert(10_000, false);
        for (int i = 0; i < 30; i++) {
            engine.tick(a, RuntimeTestSupport.exampleIndex(), dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot.NONE, true);
        }
        Map<String, Object> tree = a.saveTree(DATA_VERSION);
        ApparatusInstance b = create(machine("example:electric_furnace"));
        assertTrue(b.loadTree(tree).isEmpty());
        assertEquals(a.activeRecipe(), b.activeRecipe());
        assertEquals(29, b.activeRecipe().orElseThrow().elapsed());
        assertEquals(2, ((ItemResourceStorage) b.storage("input").orElseThrow()).totalCount()); // END input not used yet
        assertEquals(tree, b.saveTree(DATA_VERSION));
    }

    @Test
    void unknownKeysArePreservedVerbatim() {
        ApparatusInstance a = create(machine("example:electric_furnace"));
        Map<String, Object> tree = new LinkedHashMap<>(a.saveTree(DATA_VERSION));
        Object opaque = new Object(); // e.g. a platform NBT tag of a future version
        tree.put("future_feature", opaque);
        tree.put("variables", Map.of("heat", 12.5));
        tree.put("scheduled_actions", List.of(Map.of("step_id", "abc", "due", 40L)));
        ApparatusInstance b = create(machine("example:electric_furnace"));
        assertTrue(b.loadTree(tree).isEmpty());
        Map<String, Object> saved = b.saveTree(DATA_VERSION);
        assertTrue(saved.get("future_feature") == opaque);
        assertEquals(Map.of("heat", 12.5), saved.get("variables"));
        assertEquals(List.of(Map.of("step_id", "abc", "due", 40L)), saved.get("scheduled_actions"));
    }

    @Test
    void newerEnvelopeIsReadOnlyAndResavedUnchanged() {
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("envelope_version", 2);
        tree.put("definition_id", "example:electric_furnace");
        tree.put("whatever", List.of(1, 2, 3));
        ApparatusInstance a = create(machine("example:electric_furnace"));
        List<RuntimeEvent> events = a.loadTree(tree);
        assertEquals(List.of("FA-RT-002"), events.stream().map(RuntimeEvent::code).toList());
        assertTrue(a.isReadOnlyProtected());
        assertEquals(StatusReasonCode.UNSUPPORTED_ENVELOPE_VERSION, a.reasonCode());
        assertEquals(tree, a.saveTree(DATA_VERSION));
        engine().tick(a, RuntimeTestSupport.exampleIndex(), dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot.NONE, true);
        assertEquals(ApparatusOperationalState.ERRORED, a.state());
    }

    @Test
    void unreadableEnvelopeIsReadOnlyWithRawDataKept() {
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("envelope_version", 1);
        tree.put("data_version", "not a number");
        ApparatusInstance a = create(machine("example:electric_furnace"));
        assertEquals(List.of("FA-RT-014"), a.loadTree(tree).stream().map(RuntimeEvent::code).toList());
        assertEquals(StatusReasonCode.ENVELOPE_UNREADABLE, a.reasonCode());
        assertEquals(tree, a.saveTree(DATA_VERSION));
    }

    @Test
    void removedStorageAndOverCapacityMoveToPreservedStorages() {
        ApparatusDefinition original = machine("example:fluid_mixer");
        ApparatusInstance a = create(original);
        ((FluidResourceStorage) a.storage("water_in").orElseThrow()).insert(FluidVariant.of("minecraft:water"), FluidUnits.fromMillibuckets(6000), false);
        ((FluidResourceStorage) a.storage("lava_in").orElseThrow()).insert(FluidVariant.of("minecraft:lava"), FluidUnits.fromMillibuckets(500), false);
        Map<String, Object> tree = a.saveTree(DATA_VERSION);

        // After a restart: lava_in was removed and water_in shrank to 4000 mB.
        List<StorageSlotSpec> storages = new ArrayList<>();
        for (StorageSlotSpec s : original.storages()) {
            if (s.id().equals("lava_in")) {
                continue;
            }
            storages.add(s.id().equals("water_in")
                    ? StorageSlotSpec.of(s.id(), s.resourceType(), 4000, s.direction(), s.filter(), s.span()) : s);
        }
        ApparatusInstance b = create(withStorages(original, storages));
        List<RuntimeEvent> events = b.loadTree(tree);
        assertEquals(List.of("FA-RT-004", "FA-RT-003"), events.stream().map(RuntimeEvent::code).toList());
        assertEquals(FluidUnits.fromMillibuckets(4000), ((FluidResourceStorage) b.storage("water_in").orElseThrow()).droplets());
        assertEquals("over_capacity", b.preservedStorages().get("water_in").reason());
        assertEquals(FluidUnits.fromMillibuckets(2000), b.preservedStorages().get("water_in").payload().get("droplets"));
        assertEquals("removed", b.preservedStorages().get("lava_in").reason());

        // The storage comes back in a later version: preserved contents are restored.
        ApparatusInstance c = create(original);
        Map<String, Object> saved = b.saveTree(DATA_VERSION);
        assertTrue(saved.containsKey("preserved_storages"));
        c.loadTree(saved);
        assertEquals(FluidUnits.fromMillibuckets(500), ((FluidResourceStorage) c.storage("lava_in").orElseThrow()).droplets());
        assertFalse(c.preservedStorages().containsKey("lava_in"));
    }

    @Test
    void decodeRejectsBrokenDefinitionId() {
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("envelope_version", 1);
        tree.put("data_version", 1);
        tree.put("definition_id", "Not An Id");
        assertTrue(EnvelopeCodec.decode(tree) instanceof EnvelopeCodec.Unreadable);
        tree.put("definition_id", "example:electric_furnace");
        assertTrue(EnvelopeCodec.decode(tree) instanceof EnvelopeCodec.Decoded);
        assertEquals(Identifier.parse("example:electric_furnace"),
                ((EnvelopeCodec.Decoded) EnvelopeCodec.decode(tree)).envelope().definitionId());
    }
}
