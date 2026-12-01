package dev.affonso.foundryapparatus.mod.command;

import com.mojang.brigadier.CommandDispatcher;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.tooling.ClientAssets;
import dev.affonso.foundryapparatus.mod.tooling.PackCatalogExporter;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/** The {@code /foundry} command tree (spec 002 §1); permission levels are per subcommand. */
public final class FoundryCommands {

    private static final org.slf4j.Logger AUDIT = org.slf4j.LoggerFactory.getLogger("FoundryApparatus/WriteAudit");

    private FoundryCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("foundry")
                .then(Commands.literal("export-catalog").requires(source -> source.hasPermission(2))
                        .executes(context -> exportCatalog(context.getSource(), false))
                        .then(Commands.literal("overwrite").executes(context -> exportCatalog(context.getSource(), true)))));
    }

    /**
     * Writes {@code PackCatalogExport} v1 to {@code foundry_apparatus/exports/pack-catalog-<target>.json}. In singleplayer
     * (a game with a client) the catalog also lists every client asset; a dedicated server has none.
     */
    static int exportCatalog(CommandSourceStack source, boolean overwrite) {
        MinecraftServer server = source.getServer();
        Path packRoot = RuntimeSnapshotHolder.packRoot();
        if (packRoot == null) {
            source.sendFailure(Component.literal("Foundry Apparatus definitions were not loaded; there is no pack folder to write to."));
            return 0;
        }
        Optional<PackCatalog.Assets> assets = server.isDedicatedServer() ? Optional.empty() : ClientAssets.list();
        PackCatalog catalog = PackCatalogExporter.build(assets);
        String file = PackCatalogExporter.fileName();
        SafePackFileWriter.Result result = new SafePackFileWriter(packRoot, AUDIT::info).write(file, PackCatalogExporter.json(catalog), overwrite,
                new SafePackFileWriter.Requester(source.getTextName(), source.isPlayer(), server.isDedicatedServer()));
        switch (result.outcome()) {
            case WRITTEN -> {
                int tags = catalog.blockTags().size() + catalog.itemTags().size() + catalog.fluidTags().size();
                String assetLine = catalog.assets().map(a -> String.format("%d models, %d textures, %d blockstates and %d sounds",
                        a.models().size(), a.textures().size(), a.blockstates().size(), a.sounds().size()))
                        .orElse("no assets (export it in singleplayer to include the models, textures and sounds of Minecraft and every mod)");
                source.sendSuccess(() -> Component.literal(String.format("Catalog written to foundry_apparatus/%s: %d blocks, %d items, %d fluids, "
                        + "%d tags, %d data component types, %d mods; %s. Validate offline with validatePack --catalog.", file,
                        catalog.blocks().size(), catalog.items().size(), catalog.fluids().size(), tags, catalog.componentTypes().size(),
                        catalog.mods().size(), assetLine)), true);
                return 1;
            }
            case EXISTS_NEEDS_OVERWRITE -> source.sendFailure(Component.literal("foundry_apparatus/" + file
                    + " already exists. Run /foundry export-catalog overwrite to replace it."));
            case REJECTED_DEDICATED_SERVER_DISABLED -> source.sendFailure(Component.literal(
                    "Players cannot write files on a dedicated server. Run /foundry export-catalog from the server console."));
            default -> source.sendFailure(Component.literal("The catalog could not be written: " + result.detail()));
        }
        return 0;
    }
}
