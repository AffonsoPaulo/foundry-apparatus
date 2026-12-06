package dev.affonso.foundryapparatus.mod.client.integration;

import com.mojang.math.Axis;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerLayout;
import dev.affonso.foundryapparatus.core.model.ViewerLayoutRules;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** The parts of a machine recipe JEI and EMI draw the same way: the author's background and the arrow. */
public final class ViewerDrawing {

    private ViewerDrawing() {
    }

    /** The duration line, in seconds. */
    public static net.minecraft.network.chat.Component duration(
            dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView recipe) {
        return net.minecraft.network.chat.Component.translatable("foundry_apparatus.viewer.duration",
                java.math.BigDecimal.valueOf(recipe.durationTicks()).divide(java.math.BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString());
    }

    /** The layout's width, widened so every text line fits: the layout itself can't measure text. */
    public static int width(ViewerLayout layout, dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView recipe) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int width = layout.width();
        if (font == null) {
            return width;
        }
        for (ViewerLayout.Line line : layout.lines()) {
            width = Math.max(width, layout.textX() + font.width(ViewerIngredients.line(line)));
        }
        return Math.max(width, layout.textX() + font.width(duration(recipe)));
    }

    /** The background texture, from the top-left corner, if the machine sets one. */
    public static void background(GuiGraphics graphics, ViewerLayout layout) {
        layout.rules().background().ifPresent(b -> graphics.blit(ResourceLocation.fromNamespaceAndPath(b.texture().namespace(),
                "textures/" + b.texture().path() + ".png"), 0, 0, 0, 0, b.width(), b.height(), b.width(), b.height()));
    }

    /** The arrow, turned to point down when the recipe flows from top to bottom; nothing when the machine hides it. */
    public static void arrow(GuiGraphics graphics, ViewerLayout layout) {
        ViewerLayoutRules.Arrow arrow = layout.rules().arrow();
        if (!arrow.shown()) {
            return;
        }
        ResourceLocation sprite = ResourceLocation.fromNamespaceAndPath(arrow.sprite().namespace(), arrow.sprite().path());
        if (layout.rules().flow() == ViewerLayoutRules.Flow.VERTICAL) {
            graphics.pose().pushPose();
            graphics.pose().translate(layout.arrowX() + arrow.height(), layout.arrowY(), 0);
            graphics.pose().mulPose(Axis.ZP.rotationDegrees(90));
            graphics.blitSprite(sprite, 0, 0, arrow.width(), arrow.height());
            graphics.pose().popPose();
        } else {
            graphics.blitSprite(sprite, layout.arrowX(), layout.arrowY(), arrow.width(), arrow.height());
        }
    }
}
