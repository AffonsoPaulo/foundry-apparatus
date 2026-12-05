package dev.affonso.foundryapparatus.testaddon;

import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.api.v1.mc.McExtensionRegistrar;
import net.minecraft.network.chat.Component;

/** How the test addon's mana looks (spec 004 §3); found through {@code META-INF/services} like the declarative extension. */
public final class TestAddonMcExtension implements FoundryMcExtension {

    @Override
    public void register(McExtensionRegistrar registrar) {
        registrar.bindPresentation(TestAddonExtension.MANA, substance -> Component.literal("Mana"));
    }
}
