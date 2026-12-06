package dev.affonso.foundryapparatus.compat.jade;

import net.minecraft.world.level.block.Block;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;

/**
 * Jade integration (spec 004 T019): the server sends a machine's state, progress, addon storages and {@code hud_visible}
 * variables for the block a player looks at, and the client draws them. Registered for every block, because a
 * structure machine is made of other mods' blocks; the client only asks for blocks it knows belong to a machine.
 * Jade finds this class by its annotation and only when Jade is installed; this class touches no client type.
 */
@WailaPlugin
public final class FoundryJadePlugin implements IWailaPlugin {

    @Override
    public void register(IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(FoundryJadeServerProvider.INSTANCE, Block.class);
    }

    @Override
    public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(FoundryJadeClientProvider.INSTANCE, Block.class);
        registration.addTooltipCollectedCallback(FoundryJadeClientProvider::onTooltipCollected);
    }
}
