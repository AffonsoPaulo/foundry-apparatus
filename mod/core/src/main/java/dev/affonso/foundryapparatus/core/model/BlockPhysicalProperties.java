package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Physical properties of a block (machine, controller or auxiliary block).
 *
 * @param sound the block's sounds: a vanilla preset, optionally with single events replaced
 * @param mapColor vanilla map colour name, lower case ({@code metal}, {@code color_orange}…)
 * @param shape outline boxes in pixels (0–16) as seen with the front facing north; empty means a full cube
 * @param collision boxes the player bumps into; empty means the same as {@code shape}, an empty list means none
 * @param renderLayer {@code solid}, {@code cutout}, {@code cutout_mipped} or {@code translucent}
 */
public record BlockPhysicalProperties(
        double hardness,
        double blastResistance,
        int lightLevel,
        Optional<String> miningTool,
        boolean requiresCorrectTool,
        BlockSound sound,
        String mapColor,
        List<Box> shape,
        Optional<List<Box>> collision,
        String renderLayer) {

    /** Sound presets authors may name; each is a vanilla {@code SoundType} of the same name in upper case. */
    public static final List<String> SOUND_PRESETS = List.of("stone", "metal", "wood", "glass", "gravel", "grass", "sand", "snow", "wool",
            "anvil", "lantern", "chain", "copper", "copper_bulb", "copper_grate", "netherite_block", "deepslate", "deepslate_bricks",
            "polished_deepslate", "amethyst", "calcite", "tuff", "bone_block", "nether_bricks", "mud_bricks", "heavy_core", "vault",
            "honey_block", "slime_block", "bamboo_wood", "cherry_wood", "nether_wood", "moss", "sculk");

    /** Sound events an author may replace one by one. */
    public static final List<String> SOUND_EVENTS = List.of("break", "place", "step", "hit", "fall");

    /** Map colours authors may name; each is a vanilla {@code MapColor} constant of the same name in upper case. */
    public static final List<String> MAP_COLORS = List.of("none", "grass", "sand", "wool", "fire", "ice", "metal", "plant", "snow", "clay",
            "dirt", "stone", "water", "wood", "quartz", "color_orange", "color_magenta", "color_light_blue", "color_yellow",
            "color_light_green", "color_pink", "color_gray", "color_light_gray", "color_cyan", "color_purple", "color_blue",
            "color_brown", "color_green", "color_red", "color_black", "gold", "diamond", "lapis", "emerald", "podzol", "nether",
            "terracotta_white", "terracotta_orange", "terracotta_magenta", "terracotta_light_blue", "terracotta_yellow",
            "terracotta_light_green", "terracotta_pink", "terracotta_gray", "terracotta_light_gray", "terracotta_cyan",
            "terracotta_purple", "terracotta_blue", "terracotta_brown", "terracotta_green", "terracotta_red", "terracotta_black",
            "crimson_nylium", "crimson_stem", "crimson_hyphae", "warped_nylium", "warped_stem", "warped_hyphae", "warped_wart_block",
            "deepslate", "raw_iron", "glow_lichen");

    public static final List<String> RENDER_LAYERS = List.of("solid", "cutout", "cutout_mipped", "translucent");

    /** One box, in pixels from 0 to 16, with the front facing north. */
    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
    }

    /**
     * A vanilla sound preset with optional per-event replacements.
     *
     * @param events replaced events by name ({@link #SOUND_EVENTS}) → sound event id
     */
    public record BlockSound(String preset, Map<String, Identifier> events, double volume, double pitch) {
        public BlockSound {
            // sorted: the startup digest (compared between client and server) prints this map, and Map.copyOf's order
            // changes from one JVM run to the next
            events = java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(events));
        }

        public static BlockSound of(String preset) {
            return new BlockSound(preset, Map.of(), 1.0, 1.0);
        }

        public boolean customized() {
            return !events.isEmpty() || volume != 1.0 || pitch != 1.0;
        }
    }

    /** Machines look and sound like metal by default, as in modern tech mods. */
    public static final BlockPhysicalProperties DEFAULT = new BlockPhysicalProperties(3.5, 6.0, 0, Optional.empty(), false,
            BlockSound.of("metal"), "metal", List.of(), Optional.empty(), "solid");

    /** Whether the block is a full opaque cube that hides its neighbours' faces. */
    public boolean occludes() {
        return shape.isEmpty() && renderLayer.equals("solid");
    }
}
