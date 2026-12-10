package dev.affonso.foundryapparatus.platform.neoforge.client;

import dev.affonso.foundryapparatus.mod.client.ClientAssetCheck;
import dev.affonso.foundryapparatus.mod.client.ClientAssetLister;
import dev.affonso.foundryapparatus.mod.client.ClientMenuSync;
import dev.affonso.foundryapparatus.mod.client.FluidLook;
import dev.affonso.foundryapparatus.mod.client.RuntimeScreen;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.tooling.ClientAssets;
import dev.affonso.foundryapparatus.platform.neoforge.FoundryApparatusNeoForge;
import dev.affonso.foundryapparatus.platform.neoforge.network.ClientPayloadBridge;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;

/** Client-only entrypoint: hooks that must never load on a dedicated server. */
@Mod(value = FoundryApparatusNeoForge.MOD_ID, dist = Dist.CLIENT)
public final class FoundryApparatusNeoForgeClient {

    public FoundryApparatusNeoForgeClient(IEventBus modEventBus) {
        ClientAssets.install(ClientAssetLister::list);
        // GeckoLib (optional): its bridge is created by name only when it is installed (spec 003 T024).
        dev.affonso.foundryapparatus.mod.client.visual.SkeletalModels.install(
                dev.affonso.foundryapparatus.platform.PlatformServices.get().isModLoaded("geckolib"));
        modEventBus.addListener(ModelEvent.BakingCompleted.class,
                event -> ClientAssetCheck.check(event.getModelManager(), event.getModels()));
        // addons' client-only setup (spec 004 §3.1), once, on the physical client only
        modEventBus.addListener(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent.class, event -> event.enqueueWork(() ->
                dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings()
                        .runClientTasks(dev.affonso.foundryapparatus.mod.registry.ExtensionFaultLog::log)));
        // item machines' moving parts (spec 003 T022): their item model is wrapped and drawn by the item part renderer
        modEventBus.addListener(net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent.class, event ->
                dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.startup().ifPresent(snapshot -> {
                    var parts = dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusItemPartRenderer.itemsWithParts(
                            snapshot.startupModels().machines().values());
                    if (!parts.isEmpty()) {
                        event.registerItem(dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusItemPartRenderer.extensions(parts),
                                parts.keySet().toArray(net.minecraft.world.item.Item[]::new));
                    }
                }));
        modEventBus.addListener(ModelEvent.ModifyBakingResult.class, event -> {
                    // only items whose renderer was registered: a timing miss leaves the plain model, never an invisible item
                    for (var item : dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusItemPartRenderer.registered()) {
                        var key = dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusItemPartRenderer.inventoryModel(item);
                        var model = event.getModels().get(key);
                        if (model != null) {
                            event.getModels().put(key, new dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusItemPartRenderer.PartsModel(model));
                        }
                    }
                });
        // item machines' per-state looks (spec 003 T022a)
        modEventBus.addListener(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent.class, event -> event.enqueueWork(() ->
                dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.startup().ifPresent(snapshot ->
                        dev.affonso.foundryapparatus.mod.client.visual.ItemStatusModels.register(snapshot.startupModels().machines().values()))));
        modEventBus.addListener(RegisterMenuScreensEvent.class, event -> event.register(RuntimeMenu.type(), RuntimeScreen::new));
        // Animated parts (spec 003 US5): extra models for every part, and the renderer on the machine block entity types.
        modEventBus.addListener(ModelEvent.RegisterAdditional.class, event -> dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.startup()
                .ifPresent(snapshot -> snapshot.startupModels().machines().values().forEach(machine -> machine.visual().animatedParts()
                        .forEach(part -> event.register(dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusPartRenderer.partModel(part.model()))))));
        // "/foundryguide build": what the build guide's chat button runs (works with no key bound)
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.RegisterClientCommandsEvent.class,
                event -> event.getDispatcher().register(net.minecraft.commands.Commands.literal("foundryguide")
                        .then(net.minecraft.commands.Commands.literal("build").executes(c -> {
                            dev.affonso.foundryapparatus.mod.client.multiblock.BuildHologram.requestBuild();
                            return 1;
                        }))));
        // Overlays of formed structures (FR-049) go into the chunk mesh, so Sodium and Iris draw them with the terrain
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.AddSectionGeometryEvent.class, event -> {
            var renderer = dev.affonso.foundryapparatus.mod.client.multiblock.StructureOverlayRenderer.forSection(event.getSectionOrigin());
            if (renderer != null) {
                event.addRenderer(context -> renderer.render(context.getRegion(), context.getPoseStack(), context::getOrCreateChunkBuffer));
            }
            var ghosts = dev.affonso.foundryapparatus.mod.client.multiblock.BuildHologram.forSection(event.getSectionOrigin());
            if (ghosts != null) { // the build guide, in the mesh too, so shaders draw it
                event.addRenderer(context -> ghosts.render(context.getRegion(), context.getPoseStack(), context::getOrCreateChunkBuffer));
            }
        });
        dev.affonso.foundryapparatus.mod.multiblock.StructureOverlayCells.sectionRebuilder = sections -> net.minecraft.client.Minecraft.getInstance()
                .execute(() -> {
                    var mc = net.minecraft.client.Minecraft.getInstance();
                    if (mc.levelRenderer != null && mc.level != null) {
                        sections.forEach(s -> mc.levelRenderer.setSectionDirty(net.minecraft.core.SectionPos.x(s), net.minecraft.core.SectionPos.y(s),
                                net.minecraft.core.SectionPos.z(s)));
                    }
                });
        // Overlay models of structure patterns (FR-049): extra models, like animated parts
        modEventBus.addListener(ModelEvent.RegisterAdditional.class, event -> dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder.startup()
                .ifPresent(snapshot -> snapshot.startupModels().machines().values().forEach(machine -> {
                    if (machine.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier multiblock) {
                        multiblock.pattern().key().values().forEach(entry -> entry.overlay().flatMap(o -> o.model()).ifPresent(model ->
                                event.register(dev.affonso.foundryapparatus.mod.client.multiblock.StructureOverlayRenderer.model(model.toString()))));
                    }
                })));
        modEventBus.addListener(net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers.class, event -> {
            event.registerBlockEntityRenderer(dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities.single(),
                    dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusPartRenderer::new);
            event.registerBlockEntityRenderer(dev.affonso.foundryapparatus.mod.block.ApparatusBlockEntities.multiblock(),
                    dev.affonso.foundryapparatus.platform.neoforge.client.visual.ApparatusPartRenderer::new);
        });
        dev.affonso.foundryapparatus.mod.visual.StateEffectsHook.install(dev.affonso.foundryapparatus.mod.client.visual.ClientStateEffects::tick);
        dev.affonso.foundryapparatus.mod.visual.PartDrivesPayload.install(payload -> {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            if (level != null && level.getBlockEntity(net.minecraft.core.BlockPos.of(payload.pos()))
                    instanceof dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity host) {
                host.driveReceiver().accept(payload.snapshot(), level.getGameTime());
            }
        });
        dev.affonso.foundryapparatus.mod.visual.ApparatusEffectPayload.install(dev.affonso.foundryapparatus.mod.client.visual.ClientApparatusEffects::receive);
        dev.affonso.foundryapparatus.mod.multiblock.AutoBuildPayloads.Request.installSender(net.neoforged.neoforge.network.PacketDistributor::sendToServer);
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockHologramPayload.install(
                dev.affonso.foundryapparatus.mod.client.multiblock.BuildHologram::receive);
        modEventBus.addListener(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent.class,
                event -> dev.affonso.foundryapparatus.mod.client.multiblock.BuildHologram.KEYS.forEach(event::register));
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.ClientTickEvent.Post.class,
                event -> dev.affonso.foundryapparatus.mod.client.multiblock.BuildHologram.tick());
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnosticPayload.install(
                dev.affonso.foundryapparatus.mod.client.multiblock.MismatchHighlights::receive);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.RenderLevelStageEvent.class, event -> {
            // AFTER_PARTICLES gets a camera-relative pose stack (the camera rotation is already on RenderSystem's model-view
            // stack); the render-type stages such as AFTER_TRANSLUCENT_BLOCKS pass no pose stack at all.
            if (event.getStage() == net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_PARTICLES
                    && event.getPoseStack() != null) {
                var buffers = net.minecraft.client.Minecraft.getInstance().renderBuffers().bufferSource();
                dev.affonso.foundryapparatus.mod.client.multiblock.MismatchHighlights.render(event.getPoseStack(), buffers,
                        event.getCamera().getPosition());
                buffers.endBatch(net.minecraft.client.renderer.RenderType.lines());
            }
        });
        dev.affonso.foundryapparatus.mod.client.visual.ClientVisualSettings.install(
                dev.affonso.foundryapparatus.platform.neoforge.config.FoundryClientConfig::settings);
        ClientPayloadBridge.install(ClientMenuSync::fullSync, ClientMenuSync::delta);
        dev.affonso.foundryapparatus.mod.menu.MenuPayloads.installClientSender(net.neoforged.neoforge.network.PacketDistributor::sendToServer);
        // Last, so the line goes below every other mod's and is skipped when one already printed the same credit.
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,
                net.neoforged.neoforge.event.entity.player.ItemTooltipEvent.class,
                event -> dev.affonso.foundryapparatus.mod.client.OriginLine.append(event.getItemStack(), event.getToolTip()));
        FluidLook.install(fluid -> {
            IClientFluidTypeExtensions look = IClientFluidTypeExtensions.of(fluid);
            return new FluidLook.Look(look.getStillTexture(), look.getTintColor());
        });
    }
}
