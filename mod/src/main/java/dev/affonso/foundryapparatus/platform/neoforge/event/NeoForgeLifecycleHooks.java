package dev.affonso.foundryapparatus.platform.neoforge.event;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Platform;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.mod.command.FoundryCommands;
import dev.affonso.foundryapparatus.mod.pack.VirtualPacks;
import dev.affonso.foundryapparatus.mod.recipe.FoundryRecipeTypes;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.reload.FoundryReloadListener;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.packs.PackType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforgespi.language.IModInfo;

/**
 * Registration and server lifecycle on NeoForge: validation pass 1 runs once, in the first registry event this mod
 * receives, then blocks, items, the block entity type, the machine recipe type and the creative tab are registered from
 * the snapshot, and the built-in packs are added to both pack stacks. Pass 2 and the runtime are built when a server is
 * about to start (registries frozen, tags and recipes loaded, levels not loaded yet).
 */
public final class NeoForgeLifecycleHooks {

    private NeoForgeLifecycleHooks() {
    }

    public static void register(IEventBus modEventBus) {
        // the extension window opens once, before any registry fills (spec 004 T006: the first RegisterEvent, whatever registry)
        modEventBus.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, RegisterEvent.class, event -> extensions());
        modEventBus.addListener(RegisterEvent.class, NeoForgeLifecycleHooks::onRegister);
        modEventBus.addListener(AddPackFindersEvent.class, NeoForgeLifecycleHooks::onAddPackFinders);
        modEventBus.addListener(net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent.class,
                dev.affonso.foundryapparatus.platform.neoforge.network.NeoForgeNetworkRegistrar::register);
        modEventBus.addListener(net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent.class,
                dev.affonso.foundryapparatus.platform.neoforge.network.NeoForgeNetworkRegistrar::registerTasks);
        modEventBus.addListener(net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent.class,
                dev.affonso.foundryapparatus.platform.neoforge.capability.CapabilityRegistrar::register);
        NeoForge.EVENT_BUS.addListener(ServerAboutToStartEvent.class, e -> dev.affonso.foundryapparatus.mod.logic.LogicServer.start());
        NeoForge.EVENT_BUS.addListener(ServerAboutToStartEvent.class, e -> RuntimeSnapshotHolder.onServerAboutToStart(e.getServer()));
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.ServerTickEvent.Pre.class,
                e -> dev.affonso.foundryapparatus.mod.logic.LogicServer.beginTick(e.getServer().getTickCount()));
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent.class,
                e -> dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.forgetTriggers(e.getEntity().getUUID()));
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent.class,
                e -> dev.affonso.foundryapparatus.mod.network.RecipeTransferHandler.forget(e.getEntity().getUUID()));
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent.class,
                e -> dev.affonso.foundryapparatus.mod.machine.HudInspections.forget(e.getEntity().getUUID()));
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> dev.affonso.foundryapparatus.mod.machine.HudInspections.clear());
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> RuntimeSnapshotHolder.onServerStopped());
        NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, e -> dev.affonso.foundryapparatus.mod.logic.LogicServer.stop());
        modEventBus.addListener(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent.class, e -> {
            if (e.getTabKey() == net.minecraft.world.item.CreativeModeTabs.OP_BLOCKS && e.hasPermissions()) {
                e.accept(DynamicContentRegistrar.CAPTURE_WAND);
            }
        });
        NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, e -> FoundryCommands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent.class, e -> {
            if (e.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
                dev.affonso.foundryapparatus.mod.command.DiagnosticNotifications.onLogin(player);
            }
        });
        NeoForgeWorldEventHooks.register();
        NeoForge.EVENT_BUS.addListener(AddReloadListenerEvent.class, e -> e.addListener(new FoundryReloadListener()));
        // A JSON list of items is a NeoForge compound ingredient: recipe imports read its parts as plain choices.
        dev.affonso.foundryapparatus.mod.recipe.RecipeImports.compoundParts(i -> i.getCustomIngredient()
                instanceof net.neoforged.neoforge.common.crafting.CompoundIngredient compound ? java.util.Optional.of(compound.children()) : java.util.Optional.empty());
        // Tags load before the runtime exists at startup, so check once the server is up and again after each /reload.
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.server.ServerStartedEvent.class, e -> {
            dev.affonso.foundryapparatus.platform.neoforge.capability.XpFluids.reportUnresolved();
            reportCarrierMismatches();
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.TagsUpdatedEvent.class, e -> {
            if (e.getUpdateCause() == net.neoforged.neoforge.event.TagsUpdatedEvent.UpdateCause.SERVER_DATA_LOAD) {
                dev.affonso.foundryapparatus.platform.neoforge.capability.XpFluids.reportUnresolved();
            }
        });
        // After /reload the game syncs data to everyone (player == null) once recipes and tags are applied: commit then.
        NeoForge.EVENT_BUS.addListener(OnDatapackSyncEvent.class, e -> {
            if (e.getPlayer() == null) {
                try {
                    RuntimeSnapshotHolder.commitReload(e.getPlayerList().getServer());
                    dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.reloaded(e.getPlayerList().getServer());
                    dev.affonso.foundryapparatus.mod.multiblock.AutoBuilder.reloaded(e.getPlayerList().getServer());
                    dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.sendToAll(e.getPlayerList());
                } catch (RuntimeException failure) {
                    // The game's own reload steps after this event must still run.
                    org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").error("Foundry Apparatus reload commit failed", failure);
                }
            } else {
                // a player joining: recipes and tags go out now, so the viewers' structures and interactions go with them
                dev.affonso.foundryapparatus.mod.integration.ViewerSyncPayload.sendTo(e.getPlayer());
            }
        });
    }

    private static void onRegister(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            startup().ifPresent(snapshot -> event.register(Registries.BLOCK,
                    helper -> DynamicContentRegistrar.registerBlocks(snapshot, helper::register)));
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            event.register(Registries.ITEM, helper -> DynamicContentRegistrar.registerItems(helper::register));
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            event.register(Registries.BLOCK_ENTITY_TYPE, helper -> DynamicContentRegistrar.registerBlockEntityTypes(helper::register));
        } else if (event.getRegistryKey().equals(Registries.RECIPE_TYPE)) {
            event.register(Registries.RECIPE_TYPE, FoundryRecipeTypes.MACHINE_RECIPE, FoundryRecipeTypes::type);
        } else if (event.getRegistryKey().equals(Registries.RECIPE_SERIALIZER)) {
            event.register(Registries.RECIPE_SERIALIZER, FoundryRecipeTypes.MACHINE_RECIPE, FoundryRecipeTypes::serializer);
        } else if (event.getRegistryKey().equals(Registries.MENU)) {
            event.register(Registries.MENU, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine"), () -> {
                net.minecraft.world.inventory.MenuType<dev.affonso.foundryapparatus.mod.menu.RuntimeMenu> type =
                        net.neoforged.neoforge.common.extensions.IMenuTypeExtension.create(dev.affonso.foundryapparatus.mod.menu.RuntimeMenu::client);
                dev.affonso.foundryapparatus.mod.menu.RuntimeMenu.setType(type);
                return type;
            });
        } else if (event.getRegistryKey().equals(Registries.DATA_COMPONENT_TYPE)) {
            event.register(Registries.DATA_COMPONENT_TYPE, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("foundry_apparatus",
                    "apparatus_state"), () -> dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE);
            event.register(Registries.DATA_COMPONENT_TYPE, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("foundry_apparatus",
                    "visual_status"), () -> dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.VISUAL_STATUS);
        } else if (event.getRegistryKey().equals(Registries.CREATIVE_MODE_TAB)) {
            event.register(Registries.CREATIVE_MODE_TAB, helper -> DynamicContentRegistrar.registerCreativeTabs(helper::register));
        }
    }

    /** The built-in packs generated from the pack folder, at the bottom of both pack stacks. */
    private static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() == PackType.SERVER_DATA) {
            event.addRepositorySource(consumer -> VirtualPacks.serverData().ifPresent(consumer));
        } else if (event.getPackType() == PackType.CLIENT_RESOURCES) {
            event.addRepositorySource(consumer -> VirtualPacks.clientResources().ifPresent(consumer));
        }
    }

    private static Optional<LoadSnapshot> startup() {
        Path packRoot = FMLPaths.GAMEDIR.get().resolve("foundry_apparatus");
        String mcVersion = ModList.get().getModContainerById("minecraft")
                .map(c -> c.getModInfo().getVersion().toString()).orElse("1.21.1");
        Set<String> mods = ModList.get().getMods().stream().map(IModInfo::getModId).collect(Collectors.toSet());
        LoadEnvironment environment = new LoadEnvironment(SemanticVersion.tryParse(mcVersion).orElse(SemanticVersion.parse("1.21.1")),
                Platform.NEOFORGE, mods, LoadEnvironment.BUILD_FEATURES, extensions().resourceTypes(), extensions().vocabulary());
        return Optional.ofNullable(RuntimeSnapshotHolder.loadStartup(packRoot, environment));
    }

    private static dev.affonso.foundryapparatus.core.integration.ExtensionRegistry extensions;
    private static dev.affonso.foundryapparatus.mod.registry.McExtensionBindings bindings;

    /**
     * The extension registry: its window opens once, on the first registry event (before validation pass 1 of the startup
     * load), finds every addon extension, runs them after Foundry's own and freezes (spec 004 T006).
     */
    /** {@code FA-RT-009}: redstone storages and redstone recipe entries of item machines, which have no faces for redstone. */
    static void reportCarrierMismatches() {
        dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.active().ifPresent(active ->
                dev.affonso.foundryapparatus.core.runtime.InactiveFeatureDetector.detectCarrierMismatches(active.snapshot(),
                        dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog.bundled()).forEach(d -> {
                            dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.runtimeDiagnostics().report(d, java.util.Optional.empty());
                            org.slf4j.LoggerFactory.getLogger("Foundry Apparatus").warn("[{}] {}: {}", d.code(), d.location().relativePath(), d.message());
                        }));
    }

    public static synchronized dev.affonso.foundryapparatus.core.integration.ExtensionRegistry extensions() {
        if (extensions == null) {
            dev.affonso.foundryapparatus.platform.neoforge.FoundryExtensionBootstrap.Result window =
                    dev.affonso.foundryapparatus.platform.neoforge.FoundryExtensionBootstrap.open();
            extensions = window.registry();
            bindings = window.bindings();
            org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger("Foundry Apparatus");
            extensions.problems().forEach(p -> log.error("Foundry Apparatus extension: {}", p));
            bindings.diagnostics().forEach(d -> log.error("Foundry Apparatus extension binding: {} {}", d.code(), d.message()));
            dev.affonso.foundryapparatus.core.integration.ExtensionRegistry registry = extensions;
            dev.affonso.foundryapparatus.mod.registry.McExtensionBindings made = bindings;
            RuntimeSnapshotHolder.extensionFindings(() -> {
                java.util.List<dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic> all = new java.util.ArrayList<>(registry.diagnostics());
                all.addAll(made.diagnostics());
                dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap.descriptors().forEach(m -> all.addAll(m.diagnostics()));
                return all;
            });
            dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.install(extensions);
            dev.affonso.foundryapparatus.core.integration.ExtensionDispatch.defaultFaultSink(
                    dev.affonso.foundryapparatus.mod.registry.ExtensionFaultLog::log);
        }
        return extensions;
    }

    /** The Minecraft-facing bindings made in the window (presentation, connectors, client tasks). */
    public static synchronized dev.affonso.foundryapparatus.mod.registry.McExtensionBindings bindings() {
        extensions();
        return bindings;
    }
}
