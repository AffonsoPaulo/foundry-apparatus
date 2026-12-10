package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.SubstanceFill;
import dev.affonso.foundryapparatus.core.runtime.gui.SubstanceFills;
import dev.affonso.foundryapparatus.mod.menu.MenuLayout;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/**
 * How a gauge fills with what it stores (spec 004 T048): the pack's choice per substance or per storage, else the
 * substance's own look (a fluid's texture and colour, or what the addon that owns the resource type gives), else the
 * generic bar. See {@link SubstanceFills} for the order.
 */
public final class SubstanceLooks {

    private SubstanceLooks() {
    }

    static Identifier id(ResourceLocation rl) {
        return new Identifier(rl.getNamespace(), rl.getPath());
    }

    static ResourceLocation rl(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    /** The look a gauge fills with, for a fluid or addon gauge. */
    public static SubstanceFill of(MenuState.Gauge gauge, MenuLayout.Style style) {
        Optional<Identifier> substance = gauge.fluid().map(SubstanceLooks::id);
        return SubstanceFills.resolve(substance, style.substanceFills(), style.storageFill(), own(gauge));
    }

    /** The substance's own look, before any pack choice. */
    static SubstanceFill own(MenuState.Gauge gauge) {
        return switch (gauge.kind()) {
            case FLUID -> {
                Fluid fluid = gauge.fluid().map(BuiltInRegistries.FLUID::get).orElse(Fluids.EMPTY);
                FluidLook.Look look = FluidLook.of(fluid);
                // fluids were always drawn opaque
                yield new SubstanceFill(Optional.of(id(look.sprite())), Optional.empty(), OptionalInt.of(0xFF000000 | look.tint()));
            }
            case ADDON -> gauge.resourceType().map(SubstanceLooks::id).flatMap(SubstanceLooks::presentation)
                    .map(p -> dev.affonso.foundryapparatus.mod.registry.PresentationLooks.fill(p, gauge.fluid().map(SubstanceLooks::id))).orElse(SubstanceFill.NONE);
            default -> SubstanceFill.NONE;
        };
    }

    static Optional<ResourcePresentationAdapter> presentation(Identifier resourceType) {
        var bindings = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings();
        return bindings == null ? Optional.empty() : bindings.presentation(resourceType);
    }

    /**
     * Draws a fill over {@code (x, y, width, height)} (the caller cuts it to the level): a texture tiled from the
     * corner, so it stays still while the level moves, a sprite stretched, or a flat colour. False when the look says
     * nothing, so the caller draws its generic bar.
     */
    public static boolean draw(GuiGraphics graphics, SubstanceFill look, int x, int y, int width, int height,
            java.util.function.Function<Identifier, ResourceLocation> sprites) {
        int argb = look.argb();
        float a = ((argb >>> 24) & 0xFF) / 255f;
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        if (look.texture().isPresent()) {
            TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(rl(look.texture().get()));
            for (int ty = y; ty < y + height; ty += 16) {
                for (int tx = x; tx < x + width; tx += 16) {
                    graphics.blit(tx, ty, 0, 16, 16, sprite, r, g, b, a);
                }
            }
            return true;
        }
        if (look.sprite().isPresent()) {
            graphics.setColor(r, g, b, a);
            graphics.blitSprite(sprites.apply(look.sprite().get()), x, y, width, height); // a missing sprite falls back to the theme's
            graphics.setColor(1f, 1f, 1f, 1f);
            return true;
        }
        if (look.flat()) {
            graphics.fill(x, y, x + width, y + height, argb);
            return true;
        }
        return false;
    }
}
