package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import dev.affonso.foundryapparatus.core.runtime.storage.SideConfigMatrix;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Per-storage side configuration: defaults for every storage, edits per storage and face, deviations and reset. */
class SideConfigMatrixTest {

    private static SideConfigMatrix matrix(boolean editable) {
        return new SideConfigMatrix(Map.of(RelativeFace.FRONT, SideMode.NONE, RelativeFace.BOTTOM, SideMode.OUT),
                List.of("water", "items"), editable);
    }

    @Test
    void defaultsApplyToEveryStorageAndUnlistedFacesAreBoth() {
        SideConfigMatrix m = matrix(true);
        for (String id : List.of("water", "items", "unknown")) {
            assertEquals(SideMode.NONE, m.mode(id, RelativeFace.FRONT));
            assertEquals(SideMode.OUT, m.mode(id, RelativeFace.BOTTOM));
            assertEquals(SideMode.BOTH, m.mode(id, RelativeFace.TOP));
        }
        assertTrue(m.deviations().isEmpty());
    }

    @Test
    void storagesAreConfiguredIndependently() {
        SideConfigMatrix m = matrix(true);
        assertTrue(m.set("water", RelativeFace.TOP, SideMode.IN));
        assertTrue(m.set("items", RelativeFace.TOP, SideMode.OUT));
        assertEquals(SideMode.IN, m.mode("water", RelativeFace.TOP));
        assertEquals(SideMode.OUT, m.mode("items", RelativeFace.TOP), "the same face serves each storage its own way");
        assertFalse(m.set("ghost", RelativeFace.TOP, SideMode.IN), "unknown storages are refused");
        assertEquals(Map.of("water", Map.of(RelativeFace.TOP, SideMode.IN), "items", Map.of(RelativeFace.TOP, SideMode.OUT)), m.deviations());
        assertTrue(m.set("water", RelativeFace.TOP, SideMode.BOTH), "back to the default");
        assertEquals(Map.of("items", Map.of(RelativeFace.TOP, SideMode.OUT)), m.deviations());
    }

    @Test
    void resetRestoreAndLockedDefinitions() {
        SideConfigMatrix m = matrix(true);
        m.set("water", RelativeFace.LEFT, SideMode.NONE);
        assertTrue(m.reset());
        assertTrue(m.deviations().isEmpty());
        m.restore(Map.of("items", Map.of(RelativeFace.BACK, SideMode.IN), "removed", Map.of(RelativeFace.TOP, SideMode.IN)));
        assertEquals(SideMode.IN, m.mode("items", RelativeFace.BACK));
        assertEquals(List.of("items"), List.copyOf(m.deviations().keySet()), "deviations of removed storages are dropped");
        SideConfigMatrix locked = matrix(false);
        assertFalse(locked.set("water", RelativeFace.TOP, SideMode.IN));
        assertFalse(locked.reset());
        locked.restore(Map.of("water", Map.of(RelativeFace.TOP, SideMode.IN)));
        assertEquals(SideMode.BOTH, locked.mode("water", RelativeFace.TOP), "a locked definition ignores saved edits");
    }
}
