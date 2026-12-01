package dev.affonso.foundryapparatus.mod.command;

import com.mojang.brigadier.CommandDispatcher;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.tooling.ClientAssets;
import dev.affonso.foundryapparatus.mod.tooling.PackCatalogExporter;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;

/** The {@code /foundry} command tree (spec 002 §1); permission levels are per subcommand. */
public final class FoundryCommands {

    private static final org.slf4j.Logger AUDIT = org.slf4j.LoggerFactory.getLogger("FoundryApparatus/WriteAudit");

    private FoundryCommands() {
    }

    /** The official root command. */
    public static final String ROOT = "foundry";
    /** Shorter or longer names for the same command tree; each accepts every subcommand with the same permissions. */
    public static final java.util.List<String> ALIASES = java.util.List.of("apparatus", "foundryapparatus", "fa");

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        com.mojang.brigadier.tree.LiteralCommandNode<CommandSourceStack> root = dispatcher.register(Commands.literal(ROOT)
                .then(Commands.literal("export-catalog").requires(source -> source.hasPermission(2))
                        .executes(context -> exportCatalog(context.getSource(), false))
                        .then(Commands.literal("overwrite").executes(context -> exportCatalog(context.getSource(), true)))));
        for (String alias : ALIASES) {
            dispatcher.register(Commands.literal(alias).redirect(root));
        }
    }

    /**
     * Writes {@code PackCatalogExport} v1 to {@code foundry_apparatus/exports/pack-catalog-<target>.json}. In singleplayer
     * (a game with a client) the catalog also lists every client asset; a dedicated server has none.
     */
    static int exportCatalog(CommandSourceStack source, boolean overwrite) {
        MinecraftServer server = source.getServer();
        Path packRoot = RuntimeSnapshotHolder.packRoot();
        if (packRoot == null) {
            source.sendFailure(failed(tr("export.no_pack", "Foundry Apparatus definitions were not loaded; there is no pack folder to write to.")));
            return 0;
        }
        Optional<PackCatalog.Assets> assets = server.isDedicatedServer() ? Optional.empty() : ClientAssets.list();
        PackCatalog catalog = PackCatalogExporter.build(assets);
        String file = PackCatalogExporter.fileName();
        SafePackFileWriter.Result result = new SafePackFileWriter(packRoot, AUDIT::info).write(file, PackCatalogExporter.json(catalog), overwrite,
                new SafePackFileWriter.Requester(source.getTextName(), source.isPlayer(), server.isDedicatedServer()));
        switch (result.outcome()) {
            case WRITTEN -> {
                MutableComponent message = exported(catalog, packRoot, result.path(), !server.isDedicatedServer());
                source.sendSuccess(() -> message, true);
                return 1;
            }
            case EXISTS_NEEDS_OVERWRITE -> source.sendFailure(failed(tr("export.exists", "%s already exists.",
                    ChatText.value(file.substring(file.lastIndexOf('/') + 1)))).append(" ").append(ChatText.action(tr("action.overwrite", "Overwrite"),
                    ClickEvent.Action.SUGGEST_COMMAND, "/foundry export-catalog overwrite",
                    tr("action.overwrite.hint", "Puts /foundry export-catalog overwrite in the chat box; press Enter to replace the file"))));
            case REJECTED_DEDICATED_SERVER_DISABLED -> source.sendFailure(failed(tr("export.dedicated",
                    "Players cannot write files on a dedicated server. Run /foundry export-catalog from the server console.")));
            default -> source.sendFailure(failed(tr("export.failed", "The file could not be written: %s", result.detail())));
        }
        return 0;
    }

    private static MutableComponent failed(MutableComponent reason) {
        return ChatText.header(tr("export.failed.title", "Catalog not exported"), ChatFormatting.RED)
                .append(Component.literal("\n  ")).append(reason.withStyle(ChatFormatting.GRAY));
    }

    /** Several lines: the file with open/copy links, registry and asset counts, and a copyable offline validation command. */
    private static MutableComponent exported(PackCatalog catalog, Path packRoot, Path written, boolean localGame) {
        MutableComponent message = ChatText.header(tr("export.done", "Catalog exported"), ChatFormatting.GREEN);

        MutableComponent fileLine = ChatText.line(tr("export.file", "File:")).append(ChatText.value(written.getFileName().toString())).append(" ");
        if (localGame) {
            fileLine.append(ChatText.action(tr("action.open", "Open"), ClickEvent.Action.OPEN_FILE, written.toString(),
                    tr("action.open.hint", "Opens the catalog file"))).append(" ")
                    .append(ChatText.action(tr("action.folder", "Folder"), ClickEvent.Action.OPEN_FILE, written.getParent().toString(),
                            tr("action.folder.hint", "Opens the exports folder")));
        } else {
            fileLine.append(ChatText.action(tr("action.copy_path", "Copy path"), ClickEvent.Action.COPY_TO_CLIPBOARD, written.toString(),
                    tr("action.copy_path.hint", "Copies the path of the file on the server")));
        }
        message.append(fileLine);

        int tags = catalog.blockTags().size() + catalog.itemTags().size() + catalog.fluidTags().size();
        message.append(ChatText.line(tr("export.registries", "Registries:"))
                .append(ChatText.count(catalog.blocks().size(), tr("unit.blocks", "blocks"))).append(ChatText.separator())
                .append(ChatText.count(catalog.items().size(), tr("unit.items", "items"))).append(ChatText.separator())
                .append(ChatText.count(catalog.fluids().size(), tr("unit.fluids", "fluids"))).append(ChatText.separator())
                .append(ChatText.count(tags, tr("unit.tags", "tags"))).append(ChatText.separator())
                .append(ChatText.count(catalog.componentTypes().size(), tr("unit.component_types", "component types"))).append(ChatText.separator())
                .append(ChatText.count(catalog.mods().size(), tr("unit.mods", "mods"))));

        MutableComponent assetLine = ChatText.line(tr("export.assets", "Assets:"));
        catalog.assets().ifPresentOrElse(a -> assetLine
                .append(ChatText.count(a.models().size(), tr("unit.models", "models"))).append(ChatText.separator())
                .append(ChatText.count(a.textures().size(), tr("unit.textures", "textures"))).append(ChatText.separator())
                .append(ChatText.count(a.blockstates().size(), tr("unit.blockstates", "blockstates"))).append(ChatText.separator())
                .append(ChatText.count(a.sounds().size(), tr("unit.sounds", "sounds"))),
                () -> assetLine.append(tr("export.no_assets", "not included; export in singleplayer to list the models, textures and sounds "
                        + "of Minecraft and every mod").withStyle(ChatFormatting.YELLOW)));
        message.append(assetLine);

        String command = "./gradlew :core:validatePack --pack \"" + packRoot.toAbsolutePath() + "\" --catalog \"" + written + "\" --format text";
        message.append(ChatText.line(tr("export.validate", "Validate offline:")).append(ChatText.action(tr("action.copy_command", "Copy command"),
                ClickEvent.Action.COPY_TO_CLIPBOARD, command, tr("action.copy_command.hint", "Copies the validatePack command for this pack and catalog"))));
        return message;
    }

    private static MutableComponent tr(String key, String fallback, Object... args) {
        return ChatText.tr(key, fallback, args);
    }
}
