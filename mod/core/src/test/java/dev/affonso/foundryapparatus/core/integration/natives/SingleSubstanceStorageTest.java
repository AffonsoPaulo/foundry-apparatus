package dev.affonso.foundryapparatus.core.integration.natives;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec 004 T008: the one-substance tank behind chemicals and Source. */
class SingleSubstanceStorageTest {

    private static final Optional<Identifier> OXYGEN = Optional.of(Identifier.of("mekanism", "oxygen"));
    private static final Optional<Identifier> HYDROGEN = Optional.of(Identifier.of("mekanism", "hydrogen"));

    @Test
    void fillsUpToItsCapacityAndSimulationChangesNothing() {
        SingleSubstanceStorage tank = new SingleSubstanceStorage(1000);
        assertEquals(1000, tank.insert(OXYGEN, 1500, true));
        assertEquals(0, tank.amount(), "simulated");
        assertEquals(1000, tank.insert(OXYGEN, 1500, false));
        assertEquals(OXYGEN, tank.substance());
        assertEquals(0, tank.insert(OXYGEN, 1, false), "full");
    }

    @Test
    void holdsOneSubstanceAtATime() {
        SingleSubstanceStorage tank = new SingleSubstanceStorage(1000);
        tank.insert(OXYGEN, 100, false);
        assertEquals(0, tank.insert(HYDROGEN, 100, false), "a different chemical is refused");
        assertEquals(100, tank.extract(500, false));
        assertEquals(Optional.empty(), tank.substance(), "empty again");
        assertEquals(50, tank.insert(HYDROGEN, 50, false), "and takes any chemical");
    }

    @Test
    void refusesNegativeAmountsAndSubstanceLessInserts() {
        SingleSubstanceStorage tank = new SingleSubstanceStorage(1000);
        assertThrows(IllegalArgumentException.class, () -> tank.insert(OXYGEN, -1, false));
        assertThrows(IllegalArgumentException.class, () -> tank.extract(-1, false));
        assertThrows(IllegalArgumentException.class, () -> new SingleSubstanceStorage(-1));
        assertEquals(0, tank.insert(Optional.empty(), 10, false));
    }

    @Test
    void neverOverflowsNearLongMax() {
        SingleSubstanceStorage tank = new SingleSubstanceStorage(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE - 1, tank.insert(OXYGEN, Long.MAX_VALUE - 1, false));
        assertEquals(1, tank.insert(OXYGEN, Long.MAX_VALUE, false));
        assertEquals(Long.MAX_VALUE, tank.amount());
        assertEquals(0, tank.insert(OXYGEN, Long.MAX_VALUE, false));
    }

    @Test
    void savesAndReadsBackOnlyWhatFits() {
        SingleSubstanceStorage tank = new SingleSubstanceStorage(1000);
        tank.insert(OXYGEN, 250, false);
        Map<String, Object> saved = SingleSubstanceStorage.CODEC.encode(tank);
        assertEquals(Map.of("kind", "mekanism:oxygen", "amount", 250L), saved);
        SingleSubstanceStorage back = new SingleSubstanceStorage(1000);
        assertTrue(SingleSubstanceStorage.CODEC.decode(back, saved, 1));
        assertEquals(250, back.amount());
        assertEquals(OXYGEN, back.substance());
        assertFalse(SingleSubstanceStorage.CODEC.decode(new SingleSubstanceStorage(100), saved, 1), "over a smaller capacity");
        assertFalse(SingleSubstanceStorage.CODEC.decode(new SingleSubstanceStorage(1000), Map.of("kind", "not an id!", "amount", 5L), 1));
        assertFalse(SingleSubstanceStorage.CODEC.decode(new SingleSubstanceStorage(1000), saved, 2), "a newer codec version");
    }
}
