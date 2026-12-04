package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities;
import dev.affonso.foundryapparatus.mod.block.AuxiliaryBlock;
import dev.affonso.foundryapparatus.mod.block.AuxiliaryItem;
import dev.affonso.foundryapparatus.mod.block.ApparatusBlockItem;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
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
 * registry with a callback that performs the actual registration. Machines with a {@code single_block} carrier,
 * auxiliary blocks and auxiliary items are registered; the other carriers are reported once and arrive with their user
 * stories (spec 002 US2/US3).
 */
public final class DynamicContentRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    public static final ResourceLocation SINGLE_BLOCK_ENTITY = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "single_block");
    public static final ResourceLocation MULTIBLOCK_ENTITY = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_host");
    public static final ResourceLocation PROXY_BLOCK = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_proxy");
    private static dev.affonso.foundryapparatus.mod.block.MultiblockProxyBlock proxy;
    public static final ResourceLocation CREATIVE_TAB = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "main");

    private static final List<SingleApparatusBlock> BLOCKS = new ArrayList<>();
    private static final Map<ResourceLocation, Block> AUXILIARY_BLOCKS = new LinkedHashMap<>();
    private static final List<AuxiliaryItemDefinition> AUXILIARY_ITEMS = new ArrayList<>();
    private static final List<Item> ITEMS = new ArrayList<>();

    private DynamicContentRegistrar() {
    }

    public static void registerBlocks(LoadSnapshot startup, BiConsumer<ResourceLocation, Block> register) {
        if (!BLOCKS.isEmpty() || !AUXILIARY_BLOCKS.isEmpty() || proxy != null) {
            return;
        }
        Map<String, List<String>> skipped = new TreeMap<>();
        for (ApparatusDefinition definition : startup.startupModels().machines().values()) {
            if (definition.carrier() instanceof SingleBlockCarrier || isControllerMultiblock(definition)) {
                SingleApparatusBlock block = definition.carrier() instanceof SingleBlockCarrier
                        ? new SingleApparatusBlock(definition) : new dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock(definition);
                register.accept(location(definition), block);
                BLOCKS.add(block);
            } else {
                skipped.computeIfAbsent(definition.carrier().getClass().getSimpleName(), k -> new ArrayList<>()).add(definition.id().toString());
            }
        }
        for (AuxiliaryBlockDefinition definition : startup.startupModels().blocks().values()) {
            AuxiliaryBlock block = new AuxiliaryBlock(definition);
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(definition.header().id().namespace(), definition.header().id().path());
            register.accept(id, block);
            AUXILIARY_BLOCKS.put(id, block);
        }
        AUXILIARY_ITEMS.addAll(startup.startupModels().items().values());
        proxy = new dev.affonso.foundryapparatus.mod.block.MultiblockProxyBlock();
        register.accept(PROXY_BLOCK, proxy); // always there: worlds may hold key blocks of machines whose pack changed
        LOGGER.info("Foundry Apparatus registered {} machine block(s) and {} auxiliary block(s)", BLOCKS.size(),
                AUXILIARY_BLOCKS.size());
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
        AUXILIARY_BLOCKS.forEach((id, block) -> {
            Item item = new BlockItem(block, new Item.Properties());
            register.accept(id, item);
            ITEMS.add(item);
        });
        for (AuxiliaryItemDefinition definition : AUXILIARY_ITEMS) {
            Item item = new AuxiliaryItem(definition);
            register.accept(ResourceLocation.fromNamespaceAndPath(definition.header().id().namespace(), definition.header().id().path()), item);
            ITEMS.add(item);
        }
    }

    public static void registerBlockEntityTypes(BiConsumer<ResourceLocation, BlockEntityType<?>> register) {
        BlockEntityType<SingleApparatusBlockEntity> type = BlockEntityType.Builder.of(SingleApparatusBlockEntity::new,
                BLOCKS.stream().filter(b -> !(b instanceof dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock)).toArray(Block[]::new)).build(null);
        ApparatusBlockEntities.setSingle(type);
        register.accept(SINGLE_BLOCK_ENTITY, type);
        BlockEntityType<dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity> multiblock = BlockEntityType.Builder
                .of(dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity::new,
                        java.util.stream.Stream.concat(
                                BLOCKS.stream().filter(b -> b instanceof dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock),
                                java.util.stream.Stream.of(proxyBlock())).toArray(Block[]::new))
                .build(null);
        ApparatusBlockEntities.setMultiblock(multiblock);
        register.accept(MULTIBLOCK_ENTITY, multiblock);
    }

    /** {@code foundry_apparatus:multiblock_proxy}, the key block of every formed controllerless multiblock. */
    public static dev.affonso.foundryapparatus.mod.block.MultiblockProxyBlock proxyBlock() {
        return java.util.Objects.requireNonNull(proxy, "foundry_apparatus:multiblock_proxy is not registered yet");
    }

    /** A {@code controller} multiblock gets a controller block; controllerless ones use the shared key-block proxy. */
    public static boolean isControllerMultiblock(ApparatusDefinition definition) {
        return definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m
                && m.mode() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER;
    }

    /** Whether the machine is a placed block (single block or multiblock controller). */
    public static boolean isPlacedMachine(ApparatusDefinition definition) {
        return definition.carrier() instanceof SingleBlockCarrier || isControllerMultiblock(definition);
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
