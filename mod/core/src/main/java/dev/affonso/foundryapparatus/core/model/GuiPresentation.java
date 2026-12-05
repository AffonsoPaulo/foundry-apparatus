package dev.affonso.foundryapparatus.core.model;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * How a screen shows numbers and what it sounds like (T046 part B, FR-036).
 *
 * @param numbers {@code full} (1,234,567, the default), {@code compact} (1.23M) or {@code plain} (1234567)
 * @param units unit labels by resource ({@code energy}, {@code fluid}, {@code xp}); a missing one uses the translated default
 * @param clickSound the sound id played by buttons and side faces, or empty for silence
 * @param volume click volume, 0 to 1
 * @param pitch click pitch, 0.5 to 2
 */
public record GuiPresentation(String numbers, Map<String, String> units, Optional<String> clickSound, float volume, float pitch) {

    public static final List<String> NUMBER_FORMATS = List.of("full", "compact", "plain");
    public static final List<String> UNIT_KEYS = List.of("energy", "fluid", "xp");
    public static final String DEFAULT_CLICK = "minecraft:ui.button.click";
    public static final GuiPresentation DEFAULT = new GuiPresentation("full", Map.of(), Optional.of(DEFAULT_CLICK), 1.0f, 1.0f);

    public GuiPresentation {
        numbers = NUMBER_FORMATS.contains(numbers) ? numbers : "full";
        units = Map.copyOf(units);
        volume = Math.max(0f, Math.min(1f, volume));
        pitch = Math.max(0.5f, Math.min(2f, pitch));
    }

    /** {@code value} as this screen writes numbers. */
    public String format(long value) {
        return format(value, numbers);
    }

    /** {@code value} in the given style ({@link #NUMBER_FORMATS}); unknown styles write it in full. */
    public static String format(long value, String style) {
        return switch (style) {
            case "plain" -> Long.toString(value);
            case "compact" -> compact(value);
            default -> String.format(Locale.ROOT, "%,d", value);
        };
    }

    private static final String[] SUFFIXES = {"", "k", "M", "G", "T", "P", "E"};

    /** Up to three significant digits and a suffix, rounded down so a full tank never reads as more than it holds. */
    static String compact(long value) {
        if (value > -1000 && value < 1000) {
            return Long.toString(value);
        }
        boolean negative = value < 0;
        double v = Math.abs((double) value);
        int tier = 0;
        while (v >= 1000 && tier < SUFFIXES.length - 1) {
            v /= 1000;
            tier++;
        }
        String digits;
        if (v >= 100) {
            digits = Long.toString((long) Math.floor(v));
        } else if (v >= 10) {
            digits = trim(String.format(Locale.ROOT, "%.1f", Math.floor(v * 10) / 10));
        } else {
            digits = trim(String.format(Locale.ROOT, "%.2f", Math.floor(v * 100) / 100));
        }
        return (negative ? "-" : "") + digits + SUFFIXES[tier];
    }

    private static String trim(String s) {
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }

    /** The author's unit label for a resource, if any. */
    public Optional<String> unit(String resource) {
        return Optional.ofNullable(units.get(resource));
    }
}
