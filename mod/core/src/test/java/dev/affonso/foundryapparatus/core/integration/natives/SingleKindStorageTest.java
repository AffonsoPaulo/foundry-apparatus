package dev.affonso.foundryapparatus.core.integration.natives;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Spec 004 T010: the single-kind tank behind Ars Nouveau Source. */
class SingleKindStorageTest {

    private static final Identifier SOURCE = Identifier.of("foundry_apparatus", "source");

    @Test
    void takesItsKindWithOrWithoutNamingItAndRefusesOthers() {
        SingleKindStorage tank = new SingleKindStorage(SOURCE, 1000);
        assertEquals(300, tank.insert(Optional.empty(), 300, false));
        assertEquals(200, tank.insert(Optional.of(SOURCE), 200, false));
        assertEquals(0, tank.insert(Optional.of(Identifier.of("mekanism", "oxygen")), 10, false));
        assertEquals(Optional.of(SOURCE), tank.substance(), "recipes naming the kind match");
        assertEquals(500, tank.insert(Optional.empty(), 900, false), "up to the capacity");
        assertThrows(IllegalArgumentException.class, () -> tank.insert(Optional.of(Identifier.of("x", "y")), -1, false));
    }

    @Test
    void savesAndReadsBackOnlyWhatFits() {
        SingleKindStorage tank = new SingleKindStorage(SOURCE, 1000);
        tank.insert(Optional.empty(), 400, false);
        Map<String, Object> saved = SingleKindStorage.CODEC.encode(tank);
        SingleKindStorage back = new SingleKindStorage(SOURCE, 1000);
        assertTrue(SingleKindStorage.CODEC.decode(back, saved, 1));
        assertEquals(400, back.amount());
        assertFalse(SingleKindStorage.CODEC.decode(new SingleKindStorage(SOURCE, 100), saved, 1), "over a smaller capacity");
        assertFalse(SingleKindStorage.CODEC.decode(new SingleKindStorage(SOURCE, 1000), saved, 2), "a newer codec version");
    }
}
