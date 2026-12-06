package dev.affonso.foundryapparatus.mod.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.tooling.ClientAssets;
import dev.affonso.foundryapparatus.mod.tooling.PackCatalogExporter;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.registries.BuiltInRegistries;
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

    private static final java.util.regex.Pattern NAMESPACE = java.util.regex.Pattern.compile("[a-z0-9_.-]+");

    /** Namespaces worth suggesting: loaded mods, the common tag namespace and every namespace with registered items or blocks. */
    private static final SuggestionProvider<CommandSourceStack> NAMESPACES = (context, builder) -> {
        java.util.Set<String> namespaces = new java.util.TreeSet<>(PlatformServices.get().loadedMods().keySet());
        namespaces.add("c");
        BuiltInRegistries.ITEM.keySet().forEach(id -> namespaces.add(id.getNamespace()));
        BuiltInRegistries.BLOCK.keySet().forEach(id -> namespaces.add(id.getNamespace()));
        return SharedSuggestionProvider.suggest(namespaces, builder);
    };

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> export = Commands.literal("export").requires(source -> source.hasPermission(2))
                .executes(context -> export(context.getSource(), Optional.empty(), Optional.empty(), false))
                .then(Commands.literal("overwrite").executes(context -> export(context.getSource(), Optional.empty(), Optional.empty(), true)));
        for (PackCatalog.Section section : PackCatalog.Section.values()) {
            Optional<PackCatalog.Section> only = Optional.of(section);
            export.then(Commands.literal(section.id())
                    .executes(context -> export(context.getSource(), only, Optional.empty(), false))
                    .then(Commands.literal("overwrite").executes(context -> export(context.getSource(), only, Optional.empty(), true)))
                    .then(Commands.argument("namespace", StringArgumentType.word()).suggests(NAMESPACES)
                            .executes(context -> export(context.getSource(), only, Optional.of(StringArgumentType.getString(context, "namespace")), false))
                            .then(Commands.literal("overwrite").executes(context -> export(context.getSource(), only,
                                    Optional.of(StringArgumentType.getString(context, "namespace")), true)))));
        }
        // "export catalog" names the full catalog explicitly, next to the sections; "export" alone does the same.
        export.then(Commands.literal("catalog")
                .executes(context -> export(context.getSource(), Optional.empty(), Optional.empty(), false))
                .then(Commands.literal("overwrite").executes(context -> export(context.getSource(), Optional.empty(), Optional.empty(), true))));
        LiteralArgumentBuilder<CommandSourceStack> purge = Commands.literal("purge-missing").requires(source -> source.hasPermission(4))
                .executes(context -> LifecycleCommands.purgeMissing(context.getSource(), false))
                .then(Commands.literal("confirm").executes(context -> LifecycleCommands.purgeMissing(context.getSource(), true)));
        LiteralArgumentBuilder<CommandSourceStack> tree = Commands.literal(ROOT).then(export).then(purge);
        UtilityCommands.addTo(tree);
        AuthoringCommands.addTo(tree);
        CaptureCommands.addTo(tree);
        MachineSetVarCommand.addTo(tree);
        TraceCommand.addTo(tree);
        IntegrationsCommand.addTo(tree);
        LiteralCommandNode<CommandSourceStack> root = dispatcher.register(tree);
        for (String alias : ALIASES) {
            dispatcher.register(Commands.literal(alias).redirect(root));
        }
    }

    /**
     * Writes the full {@code PackCatalogExport} v1 ({@code exports/pack-catalog-<target>.json}) or, with a section, a
     * reference list of that section, optionally of one namespace ({@code exports/<section>[-<namespace>]-<target>.json}).
     * In singleplayer (a game with a client) the catalog also lists every client asset; a dedicated server has none.
     */
    static int export(CommandSourceStack source, Optional<PackCatalog.Section> section, Optional<String> namespace, boolean overwrite) {
        MinecraftServer server = source.getServer();
        Path packRoot = RuntimeSnapshotHolder.packRoot();
        if (packRoot == null) {
            source.sendFailure(failed(tr("export.no_pack", "Foundry Apparatus definitions were not loaded; there is no pack folder to write to.")));
            return 0;
        }
        if (namespace.isPresent() && !NAMESPACE.matcher(namespace.get()).matches()) {
            source.sendFailure(failed(tr("export.bad_namespace", "'%s' is not a valid namespace.", namespace.get())));
            return 0;
        }
        boolean localGame = !server.isDedicatedServer();
        Optional<PackCatalog.Assets> assets = localGame && section.map(s -> s == PackCatalog.Section.ASSETS).orElse(true)
                ? ClientAssets.list() : Optional.empty();
        if (section.orElse(null) == PackCatalog.Section.ASSETS && assets.isEmpty()) {
            source.sendFailure(failed(tr("export.no_client_assets", "Assets can only be listed in a game with a client (singleplayer).")));
            return 0;
        }
        PackCatalog catalog = PackCatalogExporter.build(assets);
        String file;
        String json;
        if (section.isPresent()) {
            PackCatalog part = catalog.only(section.get(), namespace);
            if (part.size(section.get()) == 0) {
                source.sendFailure(failed(tr("export.empty", "No %s from '%s' were found.", unit(section.get()), namespace.orElse("?"))));
                return 0;
            }
            file = PackCatalogExporter.partialFileName(section.get(), namespace);
            json = PackCatalogExporter.partialJson(catalog, section.get(), namespace);
            catalog = part;
        } else {
            file = PackCatalogExporter.fileName();
            json = PackCatalogExporter.json(catalog);
        }
        SafePackFileWriter.Result result = new SafePackFileWriter(packRoot, AUDIT::info).write(file, json, overwrite,
                new SafePackFileWriter.Requester(source.getTextName(), source.isPlayer(), server.isDedicatedServer(),
                        dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().serverWriteEnabled()));
        String command = "/" + ROOT + " export" + section.map(s -> " " + s.id()).orElse("") + namespace.map(n -> " " + n).orElse("");
        switch (result.outcome()) {
            case WRITTEN -> {
                MutableComponent message = section.isPresent()
                        ? exportedList(catalog, section.get(), namespace, result.path(), localGame)
                        : exported(catalog, packRoot, result.path(), localGame);
                source.sendSuccess(() -> message, true);
                return 1;
            }
            case EXISTS_NEEDS_OVERWRITE -> source.sendFailure(failed(tr("export.exists", "%s already exists.",
                    ChatText.value(file.substring(file.lastIndexOf('/') + 1)))).append(" ").append(ChatText.action(tr("action.overwrite", "Overwrite"),
                    ClickEvent.Action.SUGGEST_COMMAND, command + " overwrite",
                    tr("action.overwrite.hint", "Puts the command with overwrite in the chat box; press Enter to replace the file"))));
            case REJECTED_DEDICATED_SERVER_DISABLED -> source.sendFailure(failed(tr("export.dedicated",
                    "Players cannot write files on a dedicated server. Run the command from the server console.")));
            default -> source.sendFailure(failed(tr("export.failed", "The file could not be written: %s", result.detail())));
        }
        return 0;
    }

    private static MutableComponent unit(PackCatalog.Section section) {
        return switch (section) {
            case BLOCKS -> tr("unit.blocks", "blocks");
            case ITEMS -> tr("unit.items", "items");
            case FLUIDS -> tr("unit.fluids", "fluids");
            case TAGS -> tr("unit.tags", "tags");
            case COMPONENTS -> tr("unit.component_types", "component types");
            case MODS -> tr("unit.mods", "mods");
            case ASSETS -> tr("unit.assets", "assets");
        };
    }

    /** A reference list: the file with its links, how many entries it holds, and that it is not a catalog for validation. */
    private static MutableComponent exportedList(PackCatalog part, PackCatalog.Section section, Optional<String> namespace, Path written,
            boolean localGame) {
        MutableComponent message = ChatText.header(tr("export.list.done", "List exported"), ChatFormatting.GREEN);
        message.append(fileLine(written, localGame));
        MutableComponent contents = ChatText.line(tr("export.contents", "Contents:")).append(ChatText.count(part.size(section), unit(section)));
        namespace.ifPresent(n -> contents.append(Component.literal(" ").append(tr("export.from", "from %s", ChatText.value(n))).withStyle(ChatFormatting.GRAY)));
        message.append(contents);
        message.append(Component.literal("\n  ").append(tr("export.list.note",
                "A list for reference; validatePack --catalog needs the full catalog from /foundry export.").withStyle(ChatFormatting.DARK_GRAY)));
        return message;
    }

    private static MutableComponent fileLine(Path written, boolean localGame) {
        MutableComponent line = ChatText.line(tr("export.file", "File:")).append(ChatText.value(written.getFileName().toString())).append(" ");
        if (localGame) {
            return line.append(ChatText.action(tr("action.open", "Open"), ClickEvent.Action.OPEN_FILE, written.toString(),
                    tr("action.open.hint", "Opens the file"))).append(" ")
                    .append(ChatText.action(tr("action.folder", "Folder"), ClickEvent.Action.OPEN_FILE, written.getParent().toString(),
                            tr("action.folder.hint", "Opens the exports folder")));
        }
        return line.append(ChatText.action(tr("action.copy_path", "Copy path"), ClickEvent.Action.COPY_TO_CLIPBOARD, written.toString(),
                tr("action.copy_path.hint", "Copies the path of the file on the server")));
    }

    private static MutableComponent failed(MutableComponent reason) {
        return ChatText.header(tr("export.failed.title", "Nothing exported"), ChatFormatting.RED)
                .append(Component.literal("\n  ")).append(reason.withStyle(ChatFormatting.GRAY));
    }

    /** Several lines: the file with open/copy links, registry and asset counts, and a copyable offline validation command. */
    private static MutableComponent exported(PackCatalog catalog, Path packRoot, Path written, boolean localGame) {
        MutableComponent message = ChatText.header(tr("export.done", "Catalog exported"), ChatFormatting.GREEN);

        message.append(fileLine(written, localGame));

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
