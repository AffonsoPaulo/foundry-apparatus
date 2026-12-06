package dev.affonso.foundryapparatus.mod.client.visual;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition;
import dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * Per-state looks of item machines (spec 003 T022a): the {@code foundry_apparatus:status} item property reads the
 * operational state the server keeps on the stack, and the generated item model picks the state's model by it.
 */
public final class ItemStatusModels {

    /** The item property the generated item models' overrides test. */
    public static final ResourceLocation PROPERTY = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "status");

    /** Item properties are clamped to 0..1, so the states read 0.25 running, 0.5 paused and 0.75 errored. */
    public static final float STEP = 0.25f;

    private ItemStatusModels() {
    }

    /** Registers the property on every item machine with per-state looks; call on the client, in client setup. */
    public static void register(Iterable<ApparatusDefinition> machines) {
        for (ApparatusDefinition machine : machines) {
            if (!(machine.carrier() instanceof CarrierDefinition.ItemCarrier) || !machine.visual().hasOperationalStates()) {
                continue;
            }
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(machine.id().toString()));
            if (item != Items.AIR) {
                ItemProperties.register(item, PROPERTY, (stack, level, entity, seed) -> {
                    var world = level != null ? level : net.minecraft.client.Minecraft.getInstance().level;
                    return world == null ? 0 : ApparatusContentsHandler.visibleStatus(stack, world.getGameTime()) * STEP;
                });
            }
        }
    }
}
