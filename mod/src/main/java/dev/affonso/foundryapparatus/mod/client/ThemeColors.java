package dev.affonso.foundryapparatus.mod.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The colours of a GUI theme, read from {@code assets/<namespace>/gui_themes/<name>.json} (a pack folder or resource
 * pack can add or replace it), with a layout's own {@code colors} on top. Every key is optional: a missing or unreadable one comes from the default theme
 * ({@code foundry_apparatus:default}), and the values below are only the last resort when that file is missing too.
 * Colours are {@code #RRGGBB} or {@code #AARRGGBB}.
 */
record ThemeColors(int[] storagePalette, int energy, int blockedFace, int title, int focusOutline, int focusFill, int tintAlpha,
        int progressFill, int statusRunning, int statusPaused, int statusErrored, int statusProtected, int statusIdle, int sideTab,
        int modeIn, int modeOut, int modeBoth, int mixedFace) {

    private static final Logger LOG = LoggerFactory.getLogger("foundry_apparatus");

    static final ThemeColors BUILT_IN = new ThemeColors(
            new int[] {0x4C8BF5, 0xF59F00, 0x3BC9DB, 0xF06595, 0x9775FA, 0x51CF66, 0xFCC419, 0x20C997}, 0xE03131, 0x5A5A5A,
            0xFF404040, 0xFFFFFFFF, 0x40FFFFFF, 0x8C, 0xFFFFFFFF, 0xFF3FBF3F, 0xFFD8B030, 0xFFD03030, 0xFF9040C0, 0xFF7F7F7F, 0x7F8FA6,
            0x4C8BF5, 0xF59F00, 0x51CF66, 0xD0D0D0);

    /** The theme's colours over the default theme's, over {@link #BUILT_IN}. */
    static ThemeColors load(String theme) {
        ThemeColors defaults = read(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "default"), BUILT_IN);
        ResourceLocation id = ResourceLocation.tryParse(theme);
        return id == null || id.equals(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "default")) ? defaults : read(id, defaults);
    }

    /**
     * The layout's own colours ({@code colors} in the GUI file, already checked by the validator) over the theme's:
     * keys as in a theme file, {@code storage_palette} comma-separated and {@code status.<state>} for the indicator.
     */
    static ThemeColors load(String theme, java.util.Map<String, String> overrides) {
        ThemeColors base = load(theme);
        if (overrides.isEmpty()) {
            return base;
        }
        JsonObject o = new JsonObject();
        JsonObject status = new JsonObject();
        overrides.forEach((key, value) -> {
            if (key.equals("storage_palette")) {
                JsonArray array = new JsonArray();
                for (String c : value.split(",")) {
                    array.add(c);
                }
                o.add(key, array);
            } else if (key.equals("tint_opacity")) {
                try {
                    o.addProperty(key, Double.parseDouble(value));
                } catch (NumberFormatException ignored) {
                    // checked by the validator; a bad value keeps the theme's
                }
            } else if (key.startsWith("status.")) {
                status.addProperty(key.substring(7), value);
            } else {
                o.addProperty(key, value);
            }
        });
        o.add("status", status);
        return from(o, base, ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "layout_colors"));
    }

    private static ThemeColors read(ResourceLocation theme, ThemeColors base) {
        ResourceLocation file = ResourceLocation.fromNamespaceAndPath(theme.getNamespace(), "gui_themes/" + theme.getPath() + ".json");
        Optional<net.minecraft.server.packs.resources.Resource> resource = Minecraft.getInstance().getResourceManager().getResource(file);
        if (resource.isEmpty()) {
            return base;
        }
        try (Reader reader = new java.io.InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
            return from(JsonParser.parseReader(reader).getAsJsonObject(), base, file);
        } catch (Exception e) {
            LOG.warn("GUI theme {} could not be read ({}); its colours fall back to the default theme", file, e.getMessage());
            return base;
        }
    }

    private static ThemeColors from(JsonObject o, ThemeColors base, ResourceLocation file) {
        {
            JsonObject status = o.has("status") && o.get("status").isJsonObject() ? o.getAsJsonObject("status") : new JsonObject();
            return new ThemeColors(palette(o, base.storagePalette(), file), rgb(o, "energy", base.energy(), file),
                    rgb(o, "blocked_face", base.blockedFace(), file), argb(o, "title", base.title(), file),
                    argb(o, "focus_outline", base.focusOutline(), file), argb(o, "focus_fill", base.focusFill(), file),
                    opacity(o, base.tintAlpha(), file), argb(o, "progress_fill", base.progressFill(), file),
                    argb(status, "running", base.statusRunning(), file), argb(status, "paused", base.statusPaused(), file),
                    argb(status, "errored", base.statusErrored(), file), argb(status, "protected", base.statusProtected(), file),
                    argb(status, "idle", base.statusIdle(), file), rgb(o, "side_tab", base.sideTab(), file),
                    rgb(o, "mode_in", base.modeIn(), file), rgb(o, "mode_out", base.modeOut(), file), rgb(o, "mode_both", base.modeBoth(), file),
                    rgb(o, "mixed_face", base.mixedFace(), file));
        }
    }

    /** {@code #RRGGBB} is opaque; {@code #AARRGGBB} keeps its alpha. */
    static Optional<Integer> parse(String text) {
        if (text == null || !text.matches("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")) {
            return Optional.empty();
        }
        long value = Long.parseLong(text.substring(1), 16);
        return Optional.of(text.length() == 7 ? (int) (0xFF000000L | value) : (int) value);
    }

    private static Optional<Integer> color(JsonObject o, String key, ResourceLocation file) {
        if (!o.has(key)) {
            return Optional.empty();
        }
        JsonElement e = o.get(key);
        Optional<Integer> parsed = e.isJsonPrimitive() ? parse(e.getAsString()) : Optional.empty();
        if (parsed.isEmpty()) {
            LOG.warn("GUI theme {}: '{}' must be a colour like #e03131; the default is used", file, key);
        }
        return parsed;
    }

    private static int argb(JsonObject o, String key, int fallback, ResourceLocation file) {
        return color(o, key, file).orElse(fallback);
    }

    private static int rgb(JsonObject o, String key, int fallback, ResourceLocation file) {
        return color(o, key, file).map(c -> c & 0xFFFFFF).orElse(fallback);
    }

    private static int opacity(JsonObject o, int fallback, ResourceLocation file) {
        if (!o.has("tint_opacity")) {
            return fallback;
        }
        try {
            double value = o.get("tint_opacity").getAsDouble();
            if (value >= 0 && value <= 1) {
                return (int) Math.round(value * 255);
            }
        } catch (RuntimeException ignored) {
            // reported below
        }
        LOG.warn("GUI theme {}: 'tint_opacity' must be a number from 0 to 1; the default is used", file);
        return fallback;
    }

    private static int[] palette(JsonObject o, int[] fallback, ResourceLocation file) {
        if (!o.has("storage_palette")) {
            return fallback;
        }
        List<Integer> colors = new ArrayList<>();
        if (o.get("storage_palette").isJsonArray()) {
            JsonArray array = o.getAsJsonArray("storage_palette");
            for (JsonElement e : array) {
                if (e.isJsonPrimitive()) {
                    parse(e.getAsString()).ifPresent(c -> colors.add(c & 0xFFFFFF));
                }
            }
        }
        if (colors.isEmpty()) {
            LOG.warn("GUI theme {}: 'storage_palette' must be a list of colours like [\"#4c8bf5\"]; the default is used", file);
            return fallback;
        }
        return colors.stream().mapToInt(Integer::intValue).toArray();
    }

    /** The colour of a face set to a mode when the side configuration covers the whole machine. */
    int mode(String mode) {
        return switch (mode) {
            case "IN" -> modeIn;
            case "OUT" -> modeOut;
            case "BOTH" -> modeBoth;
            default -> blockedFace;
        };
    }

    /** The colour of a machine state shown by the status indicator. */
    int status(String state) {
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "RUNNING" -> statusRunning;
            case "PAUSED" -> statusPaused;
            case "ERRORED" -> statusErrored;
            case "PROTECTED" -> statusProtected;
            default -> statusIdle;
        };
    }
}
