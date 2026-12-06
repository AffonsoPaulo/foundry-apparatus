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
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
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
 * registry with a callback that performs the actual registration: machine blocks (single blocks and multiblock
 * controllers), item machines, auxiliary blocks and auxiliary items. Controllerless multiblocks have no block of their own.
 */
public final class DynamicContentRegistrar {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");
    public static final ResourceLocation SINGLE_BLOCK_ENTITY = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "single_block");
    public static final ResourceLocation MULTIBLOCK_ENTITY = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_host");
    public static final ResourceLocation CREATIVE_TAB = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "main");

    private static final List<SingleApparatusBlock> BLOCKS = new ArrayList<>();
    private static final Map<ResourceLocation, Block> AUXILIARY_BLOCKS = new LinkedHashMap<>();
    /** The pack's own creative tabs, in display order. */
    private static final List<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition> CREATIVE_TABS = new java.util.ArrayList<>();
    /** Who made the pack folder's content (its pack.json); read at startup with the tabs. */
    private static dev.affonso.foundryapparatus.core.model.PackIdentity PACK = dev.affonso.foundryapparatus.core.model.PackIdentity.NONE;

    /** The auxiliary blocks that are hatches, in registration order. */
    public static List<AuxiliaryBlock> hatchBlocks() {
        return AUXILIARY_BLOCKS.values().stream().filter(b -> b instanceof AuxiliaryBlock a && a.hatch().isPresent())
                .map(AuxiliaryBlock.class::cast).toList();
    }
    private static final List<AuxiliaryItemDefinition> AUXILIARY_ITEMS = new ArrayList<>();
    private static final List<Item> ITEMS = new ArrayList<>();
    public static final Item CAPTURE_WAND = new dev.affonso.foundryapparatus.mod.item.MultiblockCaptureWandItem();
    private static final Set<Item> ITEM_SET = new java.util.HashSet<>();
    private static final List<ApparatusDefinition> ITEM_MACHINES = new ArrayList<>();
    private static final List<dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderBlock> PLACEHOLDER_BLOCKS = new ArrayList<>();
    private static dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan placeholders =
            dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan.NONE;
    private static dev.affonso.foundryapparatus.core.runtime.lifecycle.PreviousIdResolver aliases;

    private DynamicContentRegistrar() {
    }

    public static void registerBlocks(LoadSnapshot startup, BiConsumer<ResourceLocation, Block> register) {
        if (!BLOCKS.isEmpty() || !AUXILIARY_BLOCKS.isEmpty() || !ITEM_MACHINES.isEmpty()) {
            return;
        }
        PACK = startup.startupModels().pack();
        CREATIVE_TABS.clear();
        CREATIVE_TABS.addAll(startup.startupModels().creativeTabs().values().stream()
                .sorted(java.util.Comparator.comparingInt(dev.affonso.foundryapparatus.core.model.CreativeTabDefinition::order)
                        .thenComparing(t -> t.id().toString()))
                .toList());
        Map<String, List<String>> skipped = new TreeMap<>();
        for (ApparatusDefinition definition : startup.startupModels().machines().values()) {
            if (definition.carrier() instanceof SingleBlockCarrier || isControllerMultiblock(definition)) {
                SingleApparatusBlock block = definition.carrier() instanceof SingleBlockCarrier
                        ? new SingleApparatusBlock(definition) : new dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock(definition);
                register.accept(location(definition), block);
                BLOCKS.add(block);
            } else if (definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier) {
                ITEM_MACHINES.add(definition);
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
        aliases = dev.affonso.foundryapparatus.core.runtime.lifecycle.PreviousIdResolver.of(startup.startupModels());
        placeholders = Lifecycle.plan(startup, aliases);
        for (var p : placeholders.placeholders()) {
            if (p.kind().hasBlock()) {
                var block = dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderBlock.create(p.id(), p.kind(), p.reason());
                register.accept(ResourceLocation.fromNamespaceAndPath(p.id().namespace(), p.id().path()), block);
                PLACEHOLDER_BLOCKS.add(block);
            }
        }
        Lifecycle.aliasBlocks(aliases);
        LOGGER.info("Foundry Apparatus registered {} machine block(s), {} item machine(s) and {} auxiliary block(s)", BLOCKS.size(),
                ITEM_MACHINES.size(), AUXILIARY_BLOCKS.size());
        skipped.forEach((carrier, ids) ->
                LOGGER.info("Foundry Apparatus does not register {} machines yet (later spec 002 milestones): {}", carrier, ids));
    }

    public static void registerItems(BiConsumer<ResourceLocation, Item> register) {
        if (!ITEMS.isEmpty()) {
            return;
        }
        for (SingleApparatusBlock block : BLOCKS) {
            Item item = new ApparatusBlockItem(block, dev.affonso.foundryapparatus.mod.item.ItemLook.apply(new Item.Properties(),
                    block.presentation(), dev.affonso.foundryapparatus.mod.item.ItemLook.descriptionId("block", block.definitionId())));
            register.accept(location(block), item);
            ITEMS.add(item);
            ITEM_SET.add(item);
        }
        for (ApparatusDefinition definition : ITEM_MACHINES) {
            Item item = new dev.affonso.foundryapparatus.mod.item.ApparatusItem(definition,
                    (dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier) definition.carrier());
            register.accept(location(definition), item);
            ITEMS.add(item);
            ITEM_SET.add(item);
        }
        AUXILIARY_BLOCKS.forEach((id, block) -> {
            var look = block instanceof dev.affonso.foundryapparatus.mod.block.AuxiliaryBlock aux ? aux.presentation()
                    : dev.affonso.foundryapparatus.core.model.ItemPresentation.DEFAULT;
            Item item = new BlockItem(block, dev.affonso.foundryapparatus.mod.item.ItemLook.apply(new Item.Properties(), look,
                    "block." + id.getNamespace() + "." + id.getPath())) {
                @Override
                public net.minecraft.network.chat.Component getName(net.minecraft.world.item.ItemStack stack) {
                    return dev.affonso.foundryapparatus.mod.item.ItemLook.name(getBlock().getName(), look);
                }

                @Override
                public String getCreatorModId(net.minecraft.world.item.ItemStack stack) {
                    return dev.affonso.foundryapparatus.mod.item.CreatorAttribution.creatorModId(stack);
                }
            };
            register.accept(id, item);
            ITEMS.add(item);
            ITEM_SET.add(item);
        });
        for (AuxiliaryItemDefinition definition : AUXILIARY_ITEMS) {
            Item item = new AuxiliaryItem(definition);
            register.accept(ResourceLocation.fromNamespaceAndPath(definition.header().id().namespace(), definition.header().id().path()), item);
            ITEMS.add(item);
            ITEM_SET.add(item);
        }
        // Built-in tool, not pack content: kept out of the pack's tabs (it goes in the vanilla Operator Utilities tab).
        register.accept(dev.affonso.foundryapparatus.mod.item.MultiblockCaptureWandItem.ID, CAPTURE_WAND);
        // Placeholders are not listed in the creative tab: they only keep what the world already holds.
        for (var p : placeholders.placeholders()) {
            register.accept(ResourceLocation.fromNamespaceAndPath(p.id().namespace(), p.id().path()),
                    new dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderItem(p.id(), p.reason()));
        }
        if (aliases != null) {
            Lifecycle.aliasItems(aliases);
        }
    }

    public static void registerBlockEntityTypes(BiConsumer<ResourceLocation, BlockEntityType<?>> register) {
        BlockEntityType<SingleApparatusBlockEntity> type = BlockEntityType.Builder.of(SingleApparatusBlockEntity::new,
                java.util.stream.Stream.concat(BLOCKS.stream().filter(b -> !(b instanceof dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock)),
                        PLACEHOLDER_BLOCKS.stream().filter(b -> b.kind() == dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest.Kind.SINGLE_BLOCK_MACHINE))
                        .toArray(Block[]::new)).build(null);
        ApparatusBlockEntities.setSingle(type);
        register.accept(SINGLE_BLOCK_ENTITY, type);
        BlockEntityType<dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity> multiblock = BlockEntityType.Builder
                .of(dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity::new,
                        java.util.stream.Stream.concat(BLOCKS.stream().filter(b -> b instanceof dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock),
                                PLACEHOLDER_BLOCKS.stream().filter(b -> b.kind() == dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest.Kind.MULTIBLOCK_CONTROLLER))
                                .toArray(Block[]::new))
                .build(null);
        ApparatusBlockEntities.setMultiblock(multiblock);
        register.accept(MULTIBLOCK_ENTITY, multiblock);
    }

    /** A {@code controller} multiblock gets a controller block; controllerless ones are structure machines, with no block of their own. */
    public static boolean isControllerMultiblock(ApparatusDefinition definition) {
        return definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier m
                && m.mode() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER;
    }

    /** Whether the machine is a placed block (single block or multiblock controller). */
    public static boolean isPlacedMachine(ApparatusDefinition definition) {
        return definition.carrier() instanceof SingleBlockCarrier || isControllerMultiblock(definition);
    }

    /** The placeholders registered at startup (empty when every previously registered id still has a definition). */
    public static dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan placeholders() {
        return placeholders;
    }

    /**
     * The default tab ("Foundry Apparatus") with the pack's content no tab of the pack lists, then the pack's own tabs in
     * their order. A tab of the pack shows its contents in the order written, skipping ids the game does not have and
     * placeholders; the default tab is left out when the pack's tabs list everything.
     */
    public static void registerCreativeTabs(BiConsumer<ResourceLocation, CreativeModeTab> register) {
        Set<ResourceLocation> listed = new java.util.HashSet<>();
        CREATIVE_TABS.forEach(t -> t.contents().forEach(e -> listed.add(ResourceLocation.fromNamespaceAndPath(e.id().namespace(), e.id().path()))));
        List<Item> unlisted = ITEMS.stream().filter(i -> !listed.contains(BuiltInRegistries.ITEM.getKey(i))).toList();
        ResourceLocation previous = null;
        if (!unlisted.isEmpty() || CREATIVE_TABS.isEmpty()) {
            register.accept(CREATIVE_TAB, CreativeModeTab.builder()
                    .title(Component.translatableWithFallback(dev.affonso.foundryapparatus.mod.pack.VirtualClientResourcePack.DEFAULT_TAB_KEY, PACK.tabTitle()))
                    .icon(() -> unlisted.isEmpty() ? new ItemStack(Items.FURNACE) : new ItemStack(unlisted.get(0)))
                    .displayItems((parameters, output) -> unlisted.forEach(output::accept))
                    .build());
            previous = CREATIVE_TAB;
        }
        for (var tab : CREATIVE_TABS) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(tab.id().namespace(), tab.id().path());
            CreativeModeTab.Builder builder = CreativeModeTab.builder()
                    .title(Component.translatableWithFallback("itemGroup." + tab.id().namespace() + "." + tab.id().path(), tab.displayName()))
                    .icon(() -> tab.icon().flatMap(i -> shown(i.id())).or(() -> tab.contents().stream().map(e -> shown(e.id()))
                            .flatMap(Optional::stream).findFirst()).map(ItemStack::new).orElseGet(() -> new ItemStack(Items.FURNACE)))
                    .displayItems((parameters, output) -> tab.contents().forEach(e -> shown(e.id()).ifPresent(output::accept)));
            if (previous != null) {
                builder.withTabsBefore(previous);
            }
            register.accept(id, builder.build());
            previous = id;
        }
    }

    /** The item a tab may show for an id: absent when the game does not have it or it is a placeholder. */
    static Optional<Item> shown(dev.affonso.foundryapparatus.core.api.Identifier id) {
        if (placeholders.placeholders().stream().anyMatch(p -> p.id().equals(id))) {
            return Optional.empty();
        }
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path())).filter(i -> i != Items.AIR);
    }

    /** The pack folder's identity, as read at startup. */
    public static dev.affonso.foundryapparatus.core.model.PackIdentity pack() {
        return PACK;
    }

    /** Whether {@code item} is content of the pack folder (a machine, block or item it registered). */
    public static boolean isPackItem(Item item) {
        return ITEM_SET.contains(item);
    }

    /** The pack's tabs, in display order (for tests). */
    public static List<dev.affonso.foundryapparatus.core.model.CreativeTabDefinition> creativeTabs() {
        return List.copyOf(CREATIVE_TABS);
    }

    private static ResourceLocation location(ApparatusDefinition definition) {
        return ResourceLocation.fromNamespaceAndPath(definition.id().namespace(), definition.id().path());
    }

    private static ResourceLocation location(SingleApparatusBlock block) {
        return ResourceLocation.fromNamespaceAndPath(block.definitionId().namespace(), block.definitionId().path());
    }
}
