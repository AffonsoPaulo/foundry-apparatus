package dev.affonso.foundryapparatus.mod.gametest;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlockEntity;
import dev.affonso.foundryapparatus.mod.item.ItemMachine;
import dev.affonso.foundryapparatus.mod.item.ItemMachines;
import dev.affonso.foundryapparatus.mod.menu.MenuState;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.machine.StructureMachine;
import dev.affonso.foundryapparatus.mod.machine.StructureMachines;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Spec 004 T007a: an addon found at startup (the test addon {@code fa_test_addon}) works in real machines. Its resource type
 * is known before the startup validation, so a machine using it loads with no {@code FA-COMPAT-001}; its storage runs
 * recipes, shows in the screen and survives breaking; its condition holds a recipe back in a block, a structure machine
 * and an item machine until it changes; and a registrar kept past the window refuses everything ({@code FA-API-004}).
 */
@GameTestHolder(FoundryApparatusNeoForge.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ExtensionBootstrapOrderGameTest {

    private static final BlockPos POS = new BlockPos(1, 1, 1);
    private static final Identifier MANA = Identifier.of("fa_test_addon", "mana");
    private static final String GATE_PROPERTY = "fa_test_addon.gate";

    private ExtensionBootstrapOrderGameTest() {
    }

    private static ItemStack cobblestone() {
        return new ItemStack(Items.COBBLESTONE);
    }

    private static long count(ApparatusInstance machine, String storage) {
        return ((ItemResourceStorage) machine.storage(storage).orElseThrow()).totalCount();
    }

    private static void feed(GameTestHelper helper, ApparatusInstance machine) {
        ((ItemResourceStorage) machine.storage("input").orElseThrow())
                .insert(MinecraftVariants.toVariant(cobblestone(), helper.getLevel().registryAccess()), 1, false);
        machine.wake();
    }

    private static ExtensionResourceStorage mana(ApparatusInstance machine) {
        return (ExtensionResourceStorage) machine.storage("mana").orElseThrow(() -> new IllegalStateException("no mana storage: " + machine.storages().keySet()));
    }

    private static SingleApparatusBlockEntity place(GameTestHelper helper, BlockPos pos, String id) {
        helper.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
        return (SingleApparatusBlockEntity) helper.getBlockEntity(pos);
    }

    /** The addon's type was known when the pack was checked: the machine using it loaded, nothing was disabled. */
    @GameTest(template = "empty_3x3x3")
    public static void aMachineUsingAnAddonTypePassesTheStartupCheck(GameTestHelper helper) {
        var snapshot = RuntimeSnapshotHolder.active().orElseThrow().snapshot();
        // GeckoLib is not installed in the test server, so its own FA-COMPAT-001 is expected; none may name the addon
        helper.assertTrue(snapshot.diagnostics().stream().noneMatch(d -> d.code().equals("FA-COMPAT-001") && d.message().contains("fa_test_addon")),
                "no FA-COMPAT-001 for the addon: " + snapshot.diagnostics().stream().filter(d -> d.code().equals("FA-COMPAT-001")).map(d -> d.message()).toList());
        helper.assertTrue(snapshot.diagnostics().stream().noneMatch(d -> d.location().relativePath().contains("mana_press")),
                "nothing reported about the mana press");
        helper.assertTrue(snapshot.disabledElements().stream().noneMatch(e -> e.contains("mana_press")), "nothing disabled: " + snapshot.disabledElements());
        helper.assertTrue(BuiltInRegistries.BLOCK.get(ResourceLocation.parse("fatest:mana_press")) != Blocks.AIR, "its block is registered");
        helper.succeed();
    }

    /** A registrar the addon keeps and calls after the window closed refuses everything. */
    @GameTest(template = "empty_3x3x3")
    public static void aRegistrarKeptPastTheWindowRefusesEverything(GameTestHelper helper) {
        AtomicReference<ExtensionRegistrar> kept = new AtomicReference<>();
        FoundryExtension real = java.util.ServiceLoader.load(FoundryExtension.class.getModule().getLayer(), FoundryExtension.class).stream()
                .filter(p -> p.type().getName().equals("dev.affonso.foundryapparatus.testaddon.TestAddonExtension")).findFirst().orElseThrow().get();
        FoundryExtension keeping = new FoundryExtension() {
            @Override
            public ApiVersion requiredApiVersion() {
                return real.requiredApiVersion();
            }

            @Override
            public void register(ExtensionRegistrar registrar) {
                kept.set(registrar);
                real.register(registrar);
            }
        };
        ExtensionRegistry registry = ExtensionRegistry.freeze(List.of(BuiltInFoundryExtension.provider(),
                new ExtensionProvider(keeping, Optional.of("fa_test_addon"), "test.Keeping")));
        helper.assertTrue(registry.diagnostics().isEmpty(), "the window itself was clean: " + registry.problems());
        ExtensionRegistry live = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.extensions();
        var late = kept.get().registerResourceType(live.resourceTypeDefinition(MANA).orElseThrow());
        helper.assertTrue(late.equals(RegistrationResult.rejected("FA-API-004")), "refused as too late: " + late);
        helper.assertTrue(registry.diagnostics().stream().map(d -> d.code()).toList().equals(List.of("FA-API-004")),
                "reported once: " + registry.problems());
        helper.succeed();
    }

    /** The addon's storage runs a recipe, shows in the screen, and stays in the machine's item when broken. */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 100)
    public static void anAddonStorageRunsShowsAndSurvivesBreaking(GameTestHelper helper) {
        SingleApparatusBlockEntity entity = place(helper, POS, "fatest:mana_press");
        ApparatusInstance machine = entity.instance().orElseThrow(() -> new IllegalStateException("the mana press has no machine"));
        helper.assertTrue(mana(machine).insert(Optional.of(MANA), 250, false) == 250, "250 mana go in");
        feed(helper, machine);
        helper.runAfterDelay(25, () -> {
            helper.assertTrue(count(machine, "output") == 1, "the recipe ran: " + count(machine, "output"));
            helper.assertTrue(mana(machine).amount() == 150, "it used 100 mana: " + mana(machine).amount());

            ServerPlayer player = helper.makeMockServerPlayerInLevel();
            BlockPos at = helper.absolutePos(POS.east());
            player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
            RuntimeMenu menu = RuntimeMenu.server(51, player.getInventory(), entity).orElseThrow(() -> new IllegalStateException("no menu"));
            MenuState.Gauge gauge = menu.snapshot().gauges().stream().filter(g -> g.storage().equals("mana")).findFirst()
                    .orElseThrow(() -> new IllegalStateException("no mana gauge: " + menu.snapshot().gauges()));
            helper.assertTrue(gauge.kind() == MenuState.GaugeKind.ADDON && gauge.amount() == 150 && gauge.capacity() == 1000,
                    "the screen shows the mana: " + gauge);
            helper.assertTrue(gauge.fluid().map(ResourceLocation::toString).equals(Optional.of("fa_test_addon:mana")), "and what it is: " + gauge);
            // the client decodes the same gauge from the screen packet
            net.minecraft.network.FriendlyByteBuf buffer = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
            try {
                MenuState.CODEC.encode(buffer, menu.snapshot());
                MenuState decoded = MenuState.CODEC.decode(buffer);
                helper.assertTrue(decoded.gauges().contains(gauge), "the client reads the same mana gauge: " + decoded.gauges());
            } finally {
                buffer.release();
            }

            helper.getLevel().destroyBlock(helper.absolutePos(POS), true);
            List<ItemEntity> drops = helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(helper.absolutePos(POS)).inflate(4));
            ItemStack item = drops.stream().map(ItemEntity::getItem)
                    .filter(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals("fatest:mana_press")).findFirst()
                    .orElseThrow(() -> new IllegalStateException("no machine item dropped: " + drops.stream().map(ItemEntity::getItem).toList()));
            drops.forEach(ItemEntity::discard);
            SingleApparatusBlockEntity placed = place(helper, POS, "fatest:mana_press");
            placed.instance().orElseThrow();
            placed.applyComponentsFromItemStack(item);
            long back = mana(placed.instance().orElseThrow()).amount();
            helper.assertTrue(back == 150, "placed back with its 150 mana: " + back);
            helper.succeed();
        });
    }

    /**
     * The addon's condition holds the recipe back in all three kinds of machine, and they start once it changes, with
     * nothing in the machines changing (they look again while asleep). The gate is a JVM-wide switch, so all three run in
     * this one test.
     */
    @GameTest(template = "empty_3x3x3", timeoutTicks = 200)
    public static void anAddonConditionHoldsEveryKindOfMachineUntilItChanges(GameTestHelper helper) {
        System.clearProperty(GATE_PROPERTY);
        ApparatusInstance block = place(helper, new BlockPos(0, 1, 0), "fatest:gated_press").instance().orElseThrow();

        BlockPos center = new BlockPos(1, 1, 2);
        helper.setBlock(center.west(), Blocks.EMERALD_BLOCK);
        helper.setBlock(center, Blocks.LAPIS_BLOCK);
        helper.setBlock(center.east(), Blocks.EMERALD_BLOCK);
        StructureMachine structure = StructureMachines.of(helper.getLevel()).formedAt(helper.absolutePos(center).asLong())
                .orElseThrow(() -> new IllegalStateException("the gated structure formed"));
        ApparatusInstance structureMachine = structure.instance().orElseThrow();

        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        ItemStack pocket = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("fatest:gated_pocket")));
        player.getInventory().setItem(20, pocket);
        ItemMachine item = ItemMachines.resolve(helper.getLevel(), pocket, Identifier.parse("fatest:gated_pocket")).orElseThrow();

        feed(helper, block);
        feed(helper, structureMachine);
        feed(helper, item.instance().orElseThrow());
        item.flush();
        for (int t = 1; t <= 120; t++) {
            helper.runAfterDelay(t, () -> player.getInventory().tick());
        }
        helper.runAfterDelay(50, () -> {
            helper.assertTrue(count(block, "output") == 0, "the block waits for the gate");
            helper.assertTrue(count(structureMachine, "output") == 0, "the structure waits for the gate");
            ItemMachine live = ItemMachines.resolve(helper.getLevel(), pocket, Identifier.parse("fatest:gated_pocket")).orElseThrow();
            helper.assertTrue(count(live.instance().orElseThrow(), "output") == 0, "the item machine waits for the gate");
            System.setProperty(GATE_PROPERTY, "open");
        });
        helper.runAfterDelay(110, () -> {
            System.clearProperty(GATE_PROPERTY);
            String counts = "block " + count(block, "output") + ", structure " + count(structureMachine, "output") + ", item ";
            helper.assertTrue(count(block, "output") == 1, "the block ran once the gate opened (" + counts + ")");
            helper.assertTrue(count(structureMachine, "output") == 1, "the structure ran once the gate opened (" + counts + ")");
            ItemMachine live = ItemMachines.resolve(helper.getLevel(), pocket, Identifier.parse("fatest:gated_pocket")).orElseThrow();
            helper.assertTrue(count(live.instance().orElseThrow(), "output") == 1, "the item machine ran once the gate opened");
            helper.succeed();
        });
    }
}
