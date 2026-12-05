package dev.affonso.foundryapparatus.core.runtime.variables;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.VariableDefinition;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.BooleanVariable;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.NumberVariable;
import dev.affonso.foundryapparatus.core.model.VariableDefinition.StringVariable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class VariableStoreTest {

    private static final SourceSpan SPAN = SourceSpan.file("machines/press.json");
    private static final NumberVariable HEAT = new NumberVariable("heat", 0, 100, 20, false, Optional.empty(), SPAN);
    private static final BooleanVariable LOCKED = new BooleanVariable("locked", false, false, SPAN);
    private static final StringVariable MODE = new StringVariable("mode", "eco", List.of("eco", "fast", "turbo"), false, SPAN);
    private static final StringVariable LABEL = new StringVariable("label", "", List.of(), false, SPAN);
    private static final CompiledVariableSchema SCHEMA = CompiledVariableSchema.of(List.of(HEAT, LOCKED, MODE, LABEL));

    private static int idx(String name) {
        return SCHEMA.indexOf(name).orElseThrow();
    }

    @Test
    void numbersAreClampedAndNonFiniteValuesRejected() {
        VariableStore s = VariableStore.defaults(SCHEMA);
        assertEquals(20.0, s.number(idx("heat")));
        assertTrue(s.addNumber(idx("heat"), 500));
        assertEquals(100.0, s.number(idx("heat")));
        assertTrue(s.subtractNumber(idx("heat"), 1000));
        assertEquals(0.0, s.number(idx("heat")));
        assertFalse(s.setNumber(idx("heat"), Double.NaN));
        assertFalse(s.setNumber(idx("heat"), Double.POSITIVE_INFINITY));
        assertEquals(0.0, s.number(idx("heat")));
        assertTrue(s.setNumber(idx("heat"), 70));
        assertTrue(s.clampNumber(idx("heat"), 10, 50));
        assertEquals(50.0, s.number(idx("heat")));
        assertFalse(s.clampNumber(idx("heat"), 60, 10));
        assertFalse(s.setNumber(idx("locked"), 1), "a boolean slot takes no number");
    }

    @Test
    void booleansAndStrings() {
        VariableStore s = VariableStore.defaults(SCHEMA);
        assertTrue(s.toggleBoolean(idx("locked")));
        assertTrue(s.bool(idx("locked")));
        assertTrue(s.cycleString(idx("mode"), false));
        assertEquals("fast", s.string(idx("mode")));
        assertTrue(s.cycleString(idx("mode"), true));
        assertTrue(s.cycleString(idx("mode"), true));
        assertEquals("turbo", s.string(idx("mode")), "cycling backwards wraps around");
        assertFalse(s.setString(idx("mode"), "warp"), "not an allowed value");
        assertFalse(s.cycleString(idx("label"), false), "a free string has nothing to cycle");
        assertTrue(s.setString(idx("label"), "a".repeat(VariableStore.MAX_STRING_LENGTH)));
        assertFalse(s.setString(idx("label"), "a".repeat(VariableStore.MAX_STRING_LENGTH + 1)));
    }

    @Test
    void savedFormOmitsDefaultsSoAMachineBackAtDefaultsSavesNothing() {
        VariableStore s = VariableStore.defaults(SCHEMA);
        assertEquals(Map.of(), s.encode());
        s.setNumber(idx("heat"), 55);
        s.setBoolean(idx("locked"), true);
        assertEquals(Map.of("heat", 55.0, "locked", true), s.encode());
        s.setNumber(idx("heat"), 20);
        s.setBoolean(idx("locked"), false);
        assertEquals(Map.of(), s.encode(), "back at the defaults, nothing is saved");
    }

    @Test
    void decodeMigratesSafely() {
        Map<String, Object> saved = new LinkedHashMap<>();
        saved.put("heat", 250);              // out of the new range: clamped silently (an Integer is fine)
        saved.put("locked", (byte) 1);       // NBT booleans arrive as bytes
        saved.put("mode", "warp");           // no longer allowed: default + reported
        saved.put("label", 7.0);             // was a number: default + reported
        saved.put("pressure", 3.5);          // removed variable: preserved verbatim
        VariableStore.Decoded d = VariableStore.decode(SCHEMA, saved);
        VariableStore s = d.store();
        assertEquals(100.0, s.number(idx("heat")));
        assertTrue(s.bool(idx("locked")));
        assertEquals("eco", s.string(idx("mode")));
        assertEquals("", s.string(idx("label")));
        assertEquals(List.of("mode", "label"), d.resetToDefault());
        assertEquals(Map.of("pressure", 3.5), s.preservedUnknown());
        assertEquals(Map.of("pressure", 3.5, "heat", 100.0, "locked", true), s.encode(), "unknown names are written back");

        VariableStore.Decoded again = VariableStore.decode(SCHEMA, s.encode());
        assertEquals(List.of(), again.resetToDefault(), "a reset is reported once: the saved form no longer has the bad value");
    }

    @Test
    void aByteIsNeverReadAsANumberAndARemovedVariableComesBack() {
        VariableStore.Decoded d = VariableStore.decode(SCHEMA, Map.of("heat", (byte) 1));
        assertEquals(List.of("heat"), d.resetToDefault(), "a byte is a saved boolean, so a number variable resets");
        CompiledVariableSchema without = CompiledVariableSchema.of(List.of(LOCKED));
        Map<String, Object> saved = VariableStore.decode(without, Map.of("heat", 42.0)).store().encode();
        assertEquals(42.0, VariableStore.decode(SCHEMA, saved).store().number(idx("heat")), "the old value returns with the variable");
    }

    @Test
    void revisionsLetEveryReaderSeeChanges() {
        VariableStore s = VariableStore.defaults(SCHEMA);
        long seen = s.revision();
        s.setNumber(idx("heat"), 20);
        assertEquals(seen, s.revision(), "setting the same value is not a change");
        s.setNumber(idx("heat"), 21);
        assertTrue(s.revision() > seen);
        assertEquals(s.revision(), s.revisionOf(idx("heat")));
        assertEquals(0, s.revisionOf(idx("locked")));
    }
}
