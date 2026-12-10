package dev.affonso.foundryapparatus.core.runtime.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.SubstanceFill;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** Spec 004 T048: which look a gauge fills with, from the pack's choice per substance down to the substance's own. */
class SubstanceFillsTest {

    private static final Identifier HYDROGEN = Identifier.parse("mekanism:hydrogen");
    private static final Identifier OXYGEN = Identifier.parse("mekanism:oxygen");
    private static final SubstanceFill OWN = new SubstanceFill(Optional.of(Identifier.parse("mekanism:liquid/liquid")), Optional.empty(),
            OptionalInt.of(0xFFFFFF));
    private static final SubstanceFill STORAGE = new SubstanceFill(Optional.empty(), Optional.empty(), OptionalInt.of(0x3366FF));
    private static final SubstanceFill RED = new SubstanceFill(Optional.empty(), Optional.empty(), OptionalInt.of(0xFF0000));

    @Test
    void theSubstancesOwnLookIsTheDefault() {
        assertEquals(OWN, SubstanceFills.resolve(Optional.of(HYDROGEN), Map.of(), SubstanceFill.NONE, OWN));
        assertEquals(SubstanceFill.NONE, SubstanceFills.resolve(Optional.empty(), Map.of(), SubstanceFill.NONE, null), "the generic bar");
    }

    @Test
    void thePackChoosesPerStorageAndPerSubstance() {
        assertEquals(STORAGE, SubstanceFills.resolve(Optional.of(HYDROGEN), Map.of(), STORAGE, OWN), "easy mode: one look for the storage");
        Map<Identifier, SubstanceFill> advanced = Map.of(OXYGEN, RED);
        assertEquals(RED, SubstanceFills.resolve(Optional.of(OXYGEN), advanced, STORAGE, OWN), "advanced mode: one look per substance");
        assertEquals(STORAGE, SubstanceFills.resolve(Optional.of(HYDROGEN), advanced, STORAGE, OWN), "other substances keep the storage's");
    }

    @Test
    void aColourAloneIsFlatAndAlwaysOpaque() {
        assertTrue(STORAGE.flat());
        assertEquals(0xFF3366FF, STORAGE.argb(), "a colour without alpha is opaque");
        assertEquals(0x80FF0000, new SubstanceFill(Optional.empty(), Optional.empty(), OptionalInt.of(0x80FF0000)).argb());
        assertEquals(SubstanceFill.WHITE, SubstanceFill.NONE.argb());
    }
}
