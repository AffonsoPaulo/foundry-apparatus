package dev.affonso.foundryapparatus.core.integration.viewer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.StructureViewProjector.MultiblockStructureView;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerSyncCodec.ViewerSync;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Spec 004 T013/T013a: structures and world interactions for recipe viewers, and the sync that carries them. */
class StructureAndInteractionViewTest {

    private static final Path REPO = Path.of(System.getProperty("foundry.repoRoot", "../.."));
    private static final LoadSnapshot EXAMPLES = new FoundryPackLoader().loadStartup(REPO.resolve("schemas/v1/examples/foundry_apparatus"),
            LoadEnvironment.defaults(), DefensiveLimits.defaults());

    private static List<WorldInteractionDescriptor> interactions() {
        return WorldInteractionExporter.extractInteractions(() -> EXAMPLES.reloadable().logicPlans());
    }

    @Test
    void aControllerMultiblockShowsItsLayersAndMaterials() {
        MultiblockStructureView furnace = StructureViewProjector.project(EXAMPLES.startupModels().machines().get(Identifier.parse("example:blast_furnace")))
                .orElseThrow();
        assertTrue(furnace.controller());
        assertEquals(List.of(3, 3, 3), List.of(furnace.sizeX(), furnace.sizeY(), furnace.sizeZ()));
        assertEquals(List.of("C", "C", "C"), List.of(furnace.layers().get(0).rows().get(0).substring(0, 1),
                furnace.layers().get(1).rows().get(0).substring(0, 1), furnace.layers().get(2).rows().get(0).substring(0, 1)));
        assertEquals(1, furnace.material('K').orElseThrow().count());
        assertTrue(furnace.material('K').orElseThrow().controller(), "K is the controller");
        assertEquals(1, furnace.material('I').orElseThrow().count());
        assertEquals(26, furnace.totalBlocks(), "every cell but the hollow middle"); // 27 cells, one space
        assertEquals(furnace.totalBlocks(), furnace.materials().stream().mapToInt(StructureViewProjector.MaterialCountView::count).sum());
    }

    @Test
    void aControllerlessStructureHasNoController() {
        MultiblockStructureView altar = StructureViewProjector.project(EXAMPLES.startupModels().machines().get(Identifier.parse("example:ritual_altar")))
                .orElseThrow();
        assertFalse(altar.controller());
        assertEquals(8, altar.material('S').orElseThrow().count());
        assertEquals("minecraft:lodestone", altar.material('A').orElseThrow().block().orElseThrow().toString());
    }

    @Test
    void onlyMultiblocksAreProjected() {
        List<MultiblockStructureView> all = StructureViewProjector.project(EXAMPLES.startupModels().machines().values());
        assertTrue(all.stream().anyMatch(v -> v.machineId().toString().equals("example:blast_furnace")));
        assertFalse(all.stream().anyMatch(v -> v.machineId().toString().equals("example:electric_furnace")));
    }

    @Test
    void theSyncCarriesStructuresAndInteractionsUnchanged() {
        List<MultiblockStructureView> structures = StructureViewProjector.project(EXAMPLES.startupModels().machines().values());
        List<WorldInteractionDescriptor> interactions = interactions();
        assertFalse(interactions.isEmpty(), "the example pack has physical interactions");
        ViewerSync back = ViewerSyncCodec.decode(ViewerSyncCodec.encode(structures, interactions));
        assertEquals(structures, back.structures());
        assertEquals(interactions.size(), back.interactions().size());
        for (int i = 0; i < interactions.size(); i++) {
            WorldInteractionDescriptor a = interactions.get(i);
            WorldInteractionDescriptor b = back.interactions().get(i);
            assertEquals(List.of(a.machine(), a.trigger(), a.sourceId(), a.conditions()), List.of(b.machine(), b.trigger(), b.sourceId(), b.conditions()));
            assertEquals(a.actions().stream().map(x -> x.type()).toList(), b.actions().stream().map(x -> x.type()).toList());
        }
        assertFalse(back.truncated());
    }

    @Test
    void aSyncOverTheLimitLeavesEntriesOutAndSaysSo() {
        List<MultiblockStructureView> structures = StructureViewProjector.project(EXAMPLES.startupModels().machines().values());
        String text = ViewerSyncCodec.encode(structures, interactions(), 700);
        assertTrue(text.length() <= 700, "within the limit: " + text.length());
        ViewerSync back = ViewerSyncCodec.decode(text);
        assertTrue(back.truncated());
        assertTrue(back.structures().size() < structures.size() || back.interactions().size() < interactions().size());
    }

    @Test
    void aMalformedSyncShowsNothing() {
        assertEquals(ViewerSync.EMPTY, ViewerSyncCodec.decode("{\"structures\":[{\"machine\":1}]}"));
        assertEquals(ViewerSync.EMPTY, ViewerSyncCodec.decode("not json"));
        assertEquals(ViewerSync.EMPTY, ViewerSyncCodec.decode(null));
    }

    @Test
    void everyBuiltInLogicIdHasAnEnglishName() throws Exception {
        String lang = Files.readString(REPO.resolve("mod/src/main/resources/assets/foundry_apparatus/lang/en_us.json"));
        List<String> missing = BuiltinVocabulary.descriptors().stream().map(d -> switch (d) {
            case TriggerDescriptor t -> LogicLabels.key(LogicLabels.Kind.TRIGGER, t.id());
            case ConditionDescriptor c -> LogicLabels.key(LogicLabels.Kind.CONDITION, c.id());
            case ActionDescriptor a -> LogicLabels.key(LogicLabels.Kind.ACTION, a.id());
            default -> null;
        }).filter(k -> k != null && !lang.contains("\"" + k + "\"")).collect(Collectors.toList());
        assertTrue(missing.isEmpty(), "logic ids without an en_us name: " + missing);
    }

    private static WorldInteractionDescriptor offering() {
        return interactions().stream().filter(d -> d.sourceId().equals("copper_offering")).findFirst().orElseThrow();
    }

    @Test
    void thePlayerSeesTheResultNotTheInnerWorkings() {
        WorldInteractionDescriptor d = offering();
        var actions = PlayerFacingInteractions.visibleActions(d);
        assertEquals(List.of("foundry_apparatus:transform_block"), actions.stream().map(a -> a.type().toString()).toList(),
                "the variable, the particles and the else branch stay off the page");
        assertEquals(40, actions.get(0).delayTicks(), "the delay before the block changes");
        assertEquals(50.0, d.chance());
        assertEquals(List.of("foundry_apparatus:weather"), PlayerFacingInteractions.visibleConditions(d).stream().map(c -> c.type().toString()).toList());
        assertEquals("thunder", ((dev.affonso.foundryapparatus.core.json.JsonValue.JsonString) PlayerFacingInteractions.visibleConditions(d).get(0)
                .params().get("is").orElseThrow()).value());
        assertEquals(java.util.Optional.of("Storm offering"), d.viewer().title());
        assertTrue(PlayerFacingInteractions.shown(d));
    }

    private static WorldInteractionDescriptor variableOnly(dev.affonso.foundryapparatus.core.model.InteractionViewer viewer) {
        var params = (dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject) dev.affonso.foundryapparatus.core.json.JsoncParser
                .parse("t.json", "{}", 8).value().orElseThrow();
        return new WorldInteractionDescriptor(Identifier.parse("mypack:m"), "r", Identifier.parse("foundry_apparatus:player_interact"), params,
                List.of(), List.of(new WorldInteractionExporter.ActionSummary(Identifier.parse("foundry_apparatus:add_variable"), params)), false, 100,
                viewer);
    }

    @Test
    void aRuleThatOnlyChangesAVariableIsLeftOutUnlessTheViewerBlockAsks() {
        var none = dev.affonso.foundryapparatus.core.model.InteractionViewer.DEFAULT;
        assertFalse(PlayerFacingInteractions.shown(variableOnly(none)));
        var steps = new dev.affonso.foundryapparatus.core.model.InteractionViewer(false, java.util.Optional.empty(), List.of(),
                List.of(Identifier.parse("foundry_apparatus:add_variable")), List.of());
        assertTrue(PlayerFacingInteractions.shown(variableOnly(steps)));
        assertEquals(1, PlayerFacingInteractions.visibleActions(variableOnly(steps)).size());
        assertFalse(PlayerFacingInteractions.shown(offeringHidden()), "hidden wins");
    }

    private static WorldInteractionDescriptor offeringHidden() {
        WorldInteractionDescriptor d = offering();
        return new WorldInteractionDescriptor(d.machine(), d.sourceId(), d.trigger(), d.triggerParams(), d.conditionDetails(), d.actions(),
                d.truncated(), d.chance(), new dev.affonso.foundryapparatus.core.model.InteractionViewer(true, java.util.Optional.empty(), List.of(),
                        List.of(), List.of()));
    }

    @Test
    void theSyncCarriesTheViewerBlockChanceDelayAndConditionParameters() {
        WorldInteractionDescriptor d = offering();
        WorldInteractionDescriptor back = ViewerSyncCodec.decode(ViewerSyncCodec.encode(List.of(), List.of(d))).interactions().get(0);
        assertEquals(d.viewer(), back.viewer());
        assertEquals(d.chance(), back.chance());
        assertEquals(d.actions().stream().map(a -> a.delayTicks() + "/" + a.otherwise()).toList(),
                back.actions().stream().map(a -> a.delayTicks() + "/" + a.otherwise()).toList());
        assertEquals(PlayerFacingInteractions.visibleConditions(d).size(), PlayerFacingInteractions.visibleConditions(back).size());
        WorldInteractionDescriptor hidden = ViewerSyncCodec.decode(ViewerSyncCodec.encode(List.of(), List.of(offeringHidden()))).interactions().get(0);
        assertTrue(hidden.viewer().hidden());
    }

    @Test
    void thePackChoosesHowThePreviewStartsAndTheSyncKeepsIt() {
        MultiblockStructureView altar = StructureViewProjector.project(EXAMPLES.startupModels().machines().get(Identifier.parse("example:ritual_altar")))
                .orElseThrow();
        assertEquals(new dev.affonso.foundryapparatus.core.model.PreviewSettings(30, 35, 12, false), altar.preview());
        MultiblockStructureView furnace = StructureViewProjector.project(EXAMPLES.startupModels().machines().get(Identifier.parse("example:blast_furnace")))
                .orElseThrow();
        assertEquals(dev.affonso.foundryapparatus.core.model.PreviewSettings.DEFAULT, furnace.preview(), "unset: the default turn");
        List<MultiblockStructureView> back = ViewerSyncCodec.decode(ViewerSyncCodec.encode(List.of(altar, furnace), List.of())).structures();
        assertEquals(altar.preview(), back.get(0).preview());
        assertEquals(furnace.preview(), back.get(1).preview());
    }
}
