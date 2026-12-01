package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockItem;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers the content of the startup snapshot, in deterministic id order. The loader hook calls one method per
 * registry with a callback that performs the actual registration. Only {@code single_block} machines exist so far;
 * the other carriers are reported once and arrive with their user stories (spec 002 US2/US3).
 */
public final class DynamicContentRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    public static final ResourceLocation SINGLE_BLOCK_ENTITY = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "single_block");
    public static final ResourceLocation CREATIVE_TAB = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "main");

    private static final List<SingleApparatusBlock> BLOCKS = new ArrayList<>();
    private static final List<Item> ITEMS = new ArrayList<>();

    private DynamicContentRegistrar() {
    }

    public static void registerBlocks(LoadSnapshot startup, BiConsumer<ResourceLocation, Block> register) {
        if (!BLOCKS.isEmpty()) {
            return;
        }
        Map<String, List<String>> skipped = new TreeMap<>();
        for (ApparatusDefinition definition : startup.startupModels().machines().values()) {
            if (definition.carrier() instanceof SingleBlockCarrier) {
                SingleApparatusBlock block = new SingleApparatusBlock(definition);
                register.accept(location(definition), block);
                BLOCKS.add(block);
            } else {
                skipped.computeIfAbsent(definition.carrier().getClass().getSimpleName(), k -> new ArrayList<>()).add(definition.id().toString());
            }
        }
        LOGGER.info("Foundry Apparatus registered {} single-block machine(s)", BLOCKS.size());
        skipped.forEach((carrier, ids) ->
                LOGGER.info("Foundry Apparatus does not register {} machines yet (later spec 002 milestones): {}", carrier, ids));
    }

    public static void registerItems(BiConsumer<ResourceLocation, Item> register) {
        if (!ITEMS.isEmpty()) {
            return;
        }
        for (SingleApparatusBlock block : BLOCKS) {
            Item item = new ApparatusBlockItem(block, new Item.Properties());
            register.accept(location(block), item);
            ITEMS.add(item);
        }
    }

    public static void registerBlockEntityTypes(BiConsumer<ResourceLocation, BlockEntityType<?>> register) {
        BlockEntityType<SingleApparatusBlockEntity> type = BlockEntityType.Builder
                .of(SingleApparatusBlockEntity::new, BLOCKS.toArray(Block[]::new)).build(null);
        ApparatusBlockEntities.setSingle(type);
        register.accept(SINGLE_BLOCK_ENTITY, type);
    }

    public static void registerCreativeTabs(BiConsumer<ResourceLocation, CreativeModeTab> register) {
        register.accept(CREATIVE_TAB, CreativeModeTab.builder()
                .title(Component.translatableWithFallback("itemGroup.foundry_apparatus.main", "Foundry Apparatus"))
                .icon(() -> ITEMS.isEmpty() ? new ItemStack(Items.FURNACE) : new ItemStack(ITEMS.get(0)))
                .displayItems((parameters, output) -> ITEMS.forEach(output::accept))
                .build());
    }

    private static ResourceLocation location(ApparatusDefinition definition) {
        return ResourceLocation.fromNamespaceAndPath(definition.id().namespace(), definition.id().path());
    }

    private static ResourceLocation location(SingleApparatusBlock block) {
        return ResourceLocation.fromNamespaceAndPath(block.definitionId().namespace(), block.definitionId().path());
    }
}
