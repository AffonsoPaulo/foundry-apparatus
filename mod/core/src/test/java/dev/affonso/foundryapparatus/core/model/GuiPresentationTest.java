package dev.affonso.foundryapparatus.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Number styles of a screen ({@code format.numbers}). */
class GuiPresentationTest {

    @Test
    void fullGroupsThousands() {
        assertEquals("1,234,567", GuiPresentation.format(1_234_567, "full"));
        assertEquals("999", GuiPresentation.format(999, "full"));
    }

    @Test
    void plainWritesTheDigits() {
        assertEquals("1234567", GuiPresentation.format(1_234_567, "plain"));
    }

    @Test
    void compactKeepsThreeDigitsAndRoundsDown() {
        assertEquals("999", GuiPresentation.format(999, "compact"));
        assertEquals("1k", GuiPresentation.format(1_000, "compact"));
        assertEquals("1.23M", GuiPresentation.format(1_234_567, "compact"));
        assertEquals("12.3k", GuiPresentation.format(12_399, "compact"));
        assertEquals("999k", GuiPresentation.format(999_999, "compact"), "never rounds up to 1M");
        assertEquals("1.99k", GuiPresentation.format(1_999, "compact"));
        assertEquals("9.22E", GuiPresentation.format(Long.MAX_VALUE, "compact"));
        assertEquals("-1.5k", GuiPresentation.format(-1_500, "compact"));
    }

    @Test
    void unknownStylesAndRangesFallBack() {
        GuiPresentation p = new GuiPresentation("fancy", java.util.Map.of(), java.util.Optional.empty(), 3f, 9f);
        assertEquals("full", p.numbers());
        assertEquals(1f, p.volume());
        assertEquals(2f, p.pitch());
    }
}
