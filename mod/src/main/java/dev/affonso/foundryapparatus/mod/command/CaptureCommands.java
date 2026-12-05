package dev.affonso.foundryapparatus.mod.command;

import static dev.affonso.foundryapparatus.mod.command.ChatText.tr;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockCaptureBuilder;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockCaptureBuilder.Capture;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockCaptureBuilder.Cell;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter;
import dev.affonso.foundryapparatus.mod.item.MultiblockCaptureWandItem;
import dev.affonso.foundryapparatus.mod.item.MultiblockCaptureWandItem.Selection;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /foundry capture export <machine_id> [controllerless] [overwrite]} and {@code /foundry capture clear}: turn the
 * capture wand's selection into a multiblock machine file in {@code machines/} (contract §1).
 */
public final class CaptureCommands {

    private static final Logger AUDIT = LoggerFactory.getLogger("Foundry Apparatus/writes");

    private CaptureCommands() {
    }

    public static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        var id = Commands.argument("machine_id", net.minecraft.commands.arguments.ResourceLocationArgument.id());
        id.executes(c -> export(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "machine_id").toString(), false, false))
                .then(Commands.literal("overwrite").executes(c -> export(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "machine_id").toString(), false, true)))
                .then(Commands.literal("controllerless")
                        .executes(c -> export(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "machine_id").toString(), true, false))
                        .then(Commands.literal("overwrite").executes(c -> export(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "machine_id").toString(), true, true))));
        root.then(Commands.literal("capture").requires(s -> s.hasPermission(2))
                .then(Commands.literal("export").then(id))
                .then(Commands.literal("clear").executes(c -> clear(c.getSource()))));
    }

    private static Optional<ItemStack> wand(ServerPlayer player) {
        for (ItemStack stack : List.of(player.getMainHandItem(), player.getOffhandItem())) {
            if (stack.getItem() instanceof MultiblockCaptureWandItem) {
                return Optional.of(stack);
            }
        }
        return Optional.empty();
    }

    static int clear(CommandSourceStack source) throws CommandSyntaxException {
        Optional<ItemStack> wand = wand(source.getPlayerOrException());
        if (wand.isEmpty()) {
            source.sendFailure(tr("capture.no_wand", "Hold the multiblock capture wand."));
            return 0;
        }
        MultiblockCaptureWandItem.setSelection(wand.get(), Selection.EMPTY);
        source.sendSuccess(() -> UtilityCommands.title(tr("capture.cleared", "Selection cleared")), false);
        return 1;
    }

    /** The blocks inside the selection, as the builder reads them. */
    static Capture capture(ServerPlayer player, Selection selection) {
        BlockPos min = selection.min();
        BlockPos max = selection.max();
        int sx = max.getX() - min.getX() + 1;
        int sy = max.getY() - min.getY() + 1;
        int sz = max.getZ() - min.getZ() + 1;
        List<Cell> cells = new ArrayList<>(sx * sy * sz);
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    BlockState state = player.level().getBlockState(min.offset(x, y, z));
                    if (state.isAir()) {
                        cells.add(Cell.AIR);
                    } else {
                        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                        cells.add(Cell.of(Identifier.of(key.getNamespace(), key.getPath())));
                    }
                }
            }
        }
        Optional<int[]> mark = selection.mark().filter(m -> m.getX() >= min.getX() && m.getX() <= max.getX() && m.getY() >= min.getY()
                && m.getY() <= max.getY() && m.getZ() >= min.getZ() && m.getZ() <= max.getZ())
                .map(m -> new int[] {m.getX() - min.getX(), m.getY() - min.getY(), m.getZ() - min.getZ()});
        return new Capture(sx, sy, sz, cells, mark);
    }

    static int export(CommandSourceStack source, String rawId, boolean controllerless, boolean overwrite) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<Identifier> id = Identifier.tryParse(rawId);
        if (id.isEmpty()) {
            source.sendFailure(tr("capture.bad_id", "'%s' is not a valid id (use namespace:path).", rawId));
            return 0;
        }
        Optional<ItemStack> wand = wand(player);
        Selection selection = wand.map(MultiblockCaptureWandItem::selection).orElse(Selection.EMPTY);
        if (!selection.complete()) {
            source.sendFailure(tr("capture.incomplete", "Set both corners with the capture wand first (left-click and right-click a block)."));
            return 0;
        }
        Optional<MutableComponent> tooBig = MultiblockCaptureWandItem.tooBig(selection, dev.affonso.foundryapparatus.core.loader.DefensiveLimits.defaults())
                .map(c -> c.copy());
        if (tooBig.isPresent()) {
            source.sendFailure(tooBig.get());
            return 0;
        }
        Path root = RuntimeSnapshotHolder.packRoot();
        if (root == null) {
            source.sendFailure(tr("export.no_pack", "Foundry Apparatus definitions were not loaded; there is no pack folder to write to."));
            return 0;
        }
        Optional<ApparatusDefinition> registered = RuntimeSnapshotHolder.active().flatMap(a -> a.machine(id.get()))
                .or(() -> RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines().get(id.get())));
        Capture capture = capture(player, selection);
        String file;
        String json;
        try {
            if (registered.isPresent()) {
                if (controllerless) {
                    source.sendFailure(tr("capture.controllerless_existing",
                            "'controllerless' only works for a new id; %s already exists and keeps its own mode.", id.get().toString()));
                    return 0;
                }
                if (!overwrite) {
                    source.sendFailure(tr("capture.exists", "%s already exists. Add 'overwrite' to replace only its structure pattern.", id.get().toString())
                            .append(" ").append(ChatText.action(tr("action.overwrite", "Overwrite"), ClickEvent.Action.SUGGEST_COMMAND,
                                    "/foundry capture export " + id.get() + " overwrite", tr("action.overwrite.hint",
                                            "Puts the command with overwrite in the chat box; press Enter to replace the file"))));
                    return 0;
                }
                file = registered.get().header().source().relativePath().replace('\\', '/');
                if (!file.startsWith("machines/")) {
                    source.sendFailure(tr("capture.not_in_machines", "%s is defined in %s, outside machines/; it cannot be rewritten.",
                            id.get().toString(), file));
                    return 0;
                }
                json = MultiblockCaptureBuilder.replacePattern(file, Files.readAllBytes(root.resolve(file)), capture);
            } else {
                file = "machines/" + id.get().path() + ".json";
                json = MultiblockCaptureBuilder.newMachine(id.get(), capture, controllerless);
            }
        } catch (MultiblockCaptureBuilder.CaptureException e) {
            source.sendFailure(tr("capture.failed", "%s", e.getMessage()));
            return 0;
        } catch (IOException e) {
            source.sendFailure(tr("export.failed", "The file could not be written: %s", String.valueOf(e.getMessage())));
            return 0;
        }
        SafePackFileWriter.Result result = new SafePackFileWriter(root, AUDIT::info).write(file, json, overwrite,
                new SafePackFileWriter.Requester(source.getTextName(), source.isPlayer(), source.getServer().isDedicatedServer(),
                        dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().serverWriteEnabled()));
        switch (result.outcome()) {
            case WRITTEN -> {
                MutableComponent message = UtilityCommands.title(tr("capture.written", "Structure captured"))
                        .append(UtilityCommands.line(tr("capture.file", "%s (%sx%sx%s)", file, capture.sizeX(), capture.sizeY(), capture.sizeZ())));
                message.append(UtilityCommands.line(registered.isPresent()
                        ? tr("capture.reload", "Only the pattern changed: run /reload to apply it. Comments in the file were not kept.")
                        : tr("capture.restart", "New machine: restart the game or server to register it, then add its storages and screen.")
                                .withStyle(ChatFormatting.YELLOW)));
                source.sendSuccess(() -> message, true);
                return 1;
            }
            case EXISTS_NEEDS_OVERWRITE -> source.sendFailure(tr("export.exists", "%s already exists.", file)
                    .append(" ").append(ChatText.action(tr("action.overwrite", "Overwrite"), ClickEvent.Action.SUGGEST_COMMAND,
                            "/foundry capture export " + id.get() + (controllerless ? " controllerless" : "") + " overwrite",
                            tr("action.overwrite.hint", "Puts the command with overwrite in the chat box; press Enter to replace the file"))));
            case REJECTED_DEDICATED_SERVER_DISABLED -> source.sendFailure(tr("export.dedicated",
                    "Players cannot write files on a dedicated server. Run the command from the server console."));
            default -> source.sendFailure(tr("export.failed", "The file could not be written: %s", result.detail()));
        }
        return 0;
    }
}
