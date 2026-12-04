package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonPointer;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCodes;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCollector;
import dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client safety net after every model bake: each block and item of the pack must have a baked model that is not the
 * missing model and uses no missing texture. This catches what the offline validator cannot see — models and textures
 * of {@code minecraft} or other mods that do not exist — and reports it as {@code FA-COMPAT-009} in the game log (nothing falls back at this point).
 * Client-only: loaded from the client entrypoint.
 */
public final class ClientAssetCheck {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    private ClientAssetCheck() {
    }

    /** Runs after the models were baked (the block model cache may not be rebuilt yet, so baked models are read directly). */
    public static List<ValidationDiagnostic> check(ModelManager models, Map<ModelResourceLocation, BakedModel> baked) {
        LoadSnapshot snapshot = RuntimeSnapshotHolder.startup().orElse(null);
        if (snapshot == null) {
            return List.of();
        }
        DiagnosticCollector out = new DiagnosticCollector(DiagnosticCatalog.bundled());
        BakedModel missing = models.getMissingModel();
        snapshot.startupModels().machines().values().forEach(machine -> {
            if (dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar.isPlacedMachine(machine)) {
                checkBlock(machine.id(), machine.header().source(), baked, missing, out);
                checkItem(machine.id(), machine.header().source(), baked, missing, out);
            }
        });
        snapshot.startupModels().blocks().values().forEach(block -> {
            checkBlock(block.header().id(), block.header().source(), baked, missing, out);
            checkItem(block.header().id(), block.header().source(), baked, missing, out);
        });
        snapshot.startupModels().items().values().forEach(item ->
                checkItem(item.header().id(), item.header().source(), baked, missing, out));
        List<ValidationDiagnostic> found = out.diagnostics();
        if (!found.isEmpty()) {
            LOGGER.warn("Foundry Apparatus found {} block or item model(s) that render with missing assets:\n{}", found.size(),
                    DiagnosticReportFormatter.formatReadableReport(found));
        }
        return found;
    }

    private static void checkBlock(Identifier id, SourceSpan source, Map<ModelResourceLocation, BakedModel> baked, BakedModel missing,
            DiagnosticCollector out) {
        Block block = BuiltInRegistries.BLOCK.get(location(id));
        if (!BuiltInRegistries.BLOCK.getKey(block).equals(location(id))) {
            return; // not registered (other carriers arrive later)
        }
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            ModelResourceLocation where = BlockModelShaper.stateToModelLocation(state);
            BakedModel model = baked.getOrDefault(where, missing);
            String problem = model == missing ? "the block model " + where + " could not be loaded"
                    : usesMissingTexture(model, state) ? "a texture used by the block model " + where + " does not exist" : null;
            if (problem != null) {
                report(out, id, source, problem);
                return;
            }
        }
    }

    private static void checkItem(Identifier id, SourceSpan source, Map<ModelResourceLocation, BakedModel> baked, BakedModel missing,
            DiagnosticCollector out) {
        if (!BuiltInRegistries.ITEM.containsKey(location(id))) {
            return;
        }
        ModelResourceLocation where = ModelResourceLocation.inventory(location(id));
        BakedModel model = baked.getOrDefault(where, missing);
        String problem = model == missing ? "the item model " + where + " could not be loaded"
                : usesMissingTexture(model, null) ? "a texture used by the item model " + where + " does not exist" : null;
        if (problem != null) {
            report(out, id, source, problem);
        }
    }

    private static void report(DiagnosticCollector out, Identifier id, SourceSpan source, String problem) {
        out.report(DiagnosticCodes.FA_COMPAT_009, source.withFieldPath(JsonPointer.child(source.fieldPath(), "visual")),
                Map.of("element", id, "detail", problem));
    }

    private static boolean usesMissingTexture(BakedModel model, BlockState state) {
        if (missing(model.getParticleIcon())) {
            return true;
        }
        RandomSource random = RandomSource.create(42L);
        for (Direction direction : Direction.values()) {
            if (model.getQuads(state, direction, random).stream().map(BakedQuad::getSprite).anyMatch(ClientAssetCheck::missing)) {
                return true;
            }
        }
        return model.getQuads(state, null, random).stream().map(BakedQuad::getSprite).anyMatch(ClientAssetCheck::missing);
    }

    private static boolean missing(TextureAtlasSprite sprite) {
        return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation());
    }

    private static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }
}
