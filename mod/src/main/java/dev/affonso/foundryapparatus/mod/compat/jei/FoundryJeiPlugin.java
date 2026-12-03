package dev.affonso.foundryapparatus.mod.compat.jei;

import dev.affonso.foundryapparatus.mod.client.RuntimeScreen;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;

/**
 * Just Enough Items integration: tells JEI where a machine screen's extra panels are, so its item list moves out of
 * their way. JEI finds this class by its annotation and only when JEI is installed; nothing else references it.
 */
@JeiPlugin
public final class FoundryJeiPlugin implements IModPlugin {

    private static final ResourceLocation UID = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "jei");

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGuiContainerHandler(RuntimeScreen.class, new IGuiContainerHandler<RuntimeScreen>() {
            @Override
            public List<Rect2i> getGuiExtraAreas(RuntimeScreen screen) {
                return screen.extraAreas();
            }
        });
    }
}
