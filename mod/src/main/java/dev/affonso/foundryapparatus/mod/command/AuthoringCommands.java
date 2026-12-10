package dev.affonso.foundryapparatus.mod.command;

import static dev.affonso.foundryapparatus.mod.command.ChatText.tr;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidUnits;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.RedstoneResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage;
import dev.affonso.foundryapparatus.core.tooling.SafePackFileWriter;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter;
import dev.affonso.foundryapparatus.core.validation.DiagnosticSeverity;
import dev.affonso.foundryapparatus.core.validation.ValidationDiagnostic;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.commands.ReloadCommand;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authoring and diagnostics commands (contract §1): reload with a report, the current diagnostics in chat or as JSON,
 * a dry-run validation of the pack folder, what a machine is doing, and giving machine items.
 */
public final class AuthoringCommands {

    private static final Logger AUDIT = LoggerFactory.getLogger("Foundry Apparatus/writes");
    public static final String REPORT_FILE = "exports/report.json";

    /** The last {@code /foundry validate} result and the reload generation it was made against. */
    private record Validation(List<ValidationDiagnostic> diagnostics, long generation) {
    }

    private static volatile Validation lastValidation;

    private AuthoringCommands() {
    }

    public static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("reload").requires(s -> s.hasPermission(2)).executes(c -> reload(c.getSource())));
        root.then(Commands.literal("report").requires(s -> s.hasPermission(2))
                .executes(c -> report(c.getSource(), 1))
                .then(Commands.argument("page", IntegerArgumentType.integer(1)).executes(c -> report(c.getSource(), IntegerArgumentType.getInteger(c, "page"))))
                .then(Commands.literal("write").executes(c -> reportWrite(c.getSource()))));
        root.then(Commands.literal("validate").requires(s -> s.hasPermission(2)).executes(c -> validate(c.getSource())));
        for (String name : List.of("machine", "debug")) {
            var node = Commands.literal(name).requires(s -> s.hasPermission(2));
            if (name.equals("machine")) {
                node.then(Commands.literal("inspect").executes(c -> inspect(c.getSource())));
            } else {
                node.executes(c -> inspect(c.getSource()));
            }
            root.then(node);
        }
        root.then(Commands.literal("give").requires(s -> s.hasPermission(4))
                .then(Commands.argument("machine", net.minecraft.commands.arguments.ResourceLocationArgument.id())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(RuntimeSnapshotHolder.active().map(a -> a.snapshot().startupModels()
                                .machines().keySet().stream().map(Identifier::toString).toList()).orElse(List.of()), b))
                        .executes(c -> give(c.getSource(), net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "machine").toString(), false))
                        .then(Commands.literal("filled").executes(c -> give(c.getSource(),
                                net.minecraft.commands.arguments.ResourceLocationArgument.getId(c, "machine").toString(), true)))));
    }

    // ------------------------------------------------------------------------------------------ diagnostics

    /** What {@code /foundry report} shows: a validation made since the last reload, or the loaded definitions plus runtime problems. */
    static List<ValidationDiagnostic> current() {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        Validation validation = lastValidation;
        if (validation != null && active.map(a -> a.generation() == validation.generation()).orElse(true)) {
            return validation.diagnostics();
        }
        List<ValidationDiagnostic> loaded = active.map(a -> a.snapshot().diagnostics())
                .or(() -> RuntimeSnapshotHolder.startup().map(LoadSnapshot::diagnostics)).orElse(List.of());
        return RuntimeSnapshotHolder.runtimeDiagnostics().mergeWith(loaded);
    }

    static int reload(CommandSourceStack source) {
        // The game's own reload, with the same pack selection; the Foundry report follows when the reload commits.
        ReloadCommand.reloadPacks(source.getServer().getPackRepository().getSelectedIds(), source);
        return 1;
    }

    static int report(CommandSourceStack source, int page) {
        List<ValidationDiagnostic> diagnostics = sorted(current());
        MutableComponent header = UtilityCommands.title(tr("report.title", "Diagnostics")).append(counts(diagnostics))
                .append(Component.literal(" ")).append(ChatText.action(tr("report.write", "write JSON"), ClickEvent.Action.RUN_COMMAND,
                        "/foundry report write", tr("report.write.hover", "Write the report to %s", REPORT_FILE)));
        if (diagnostics.isEmpty()) {
            return UtilityCommands.send(source, header.append(UtilityCommands.line(tr("report.clean", "No problems found."))), 1);
        }
        List<MutableComponent> rows = rows(diagnostics);
        return UtilityCommands.send(source, UtilityCommands.paged(header, rows, page, "/foundry report"), rows.size());
    }

    private static List<ValidationDiagnostic> sorted(List<ValidationDiagnostic> diagnostics) {
        List<ValidationDiagnostic> out = new ArrayList<>(diagnostics);
        out.sort((a, b) -> Integer.compare(rank(a.severity()), rank(b.severity())));
        return out;
    }

    private static int rank(DiagnosticSeverity severity) {
        return switch (severity) {
            case ERROR -> 0;
            case WARNING -> 1;
            default -> 2;
        };
    }

    static MutableComponent counts(List<ValidationDiagnostic> diagnostics) {
        long errors = diagnostics.stream().filter(d -> d.severity() == DiagnosticSeverity.ERROR).count();
        long warnings = diagnostics.stream().filter(d -> d.severity() == DiagnosticSeverity.WARNING).count();
        long info = diagnostics.size() - errors - warnings;
        return Component.literal(" ").append(ChatText.count(errors, errors == 1 ? tr("unit.error", "error") : tr("unit.errors", "errors"))
                        .withStyle(errors > 0 ? ChatFormatting.RED : ChatFormatting.WHITE))
                .append(ChatText.separator()).append(ChatText.count(warnings, warnings == 1 ? tr("unit.warning", "warning") : tr("unit.warnings", "warnings"))
                        .withStyle(warnings > 0 ? ChatFormatting.YELLOW : ChatFormatting.WHITE))
                .append(ChatText.separator()).append(ChatText.count(info, tr("unit.info", "info")));
    }

    /** The chat width a diagnostic line keeps to, so lines never wrap into a ragged block (the full text is on hover). */
    static final int LINE_CHARS = 46;

    /**
     * One entry per code and file: diagnostics that repeat the same code in the same file (an import leaving out
     * recipes for several reasons, say) share one entry whose hover lists them all.
     */
    static List<MutableComponent> rows(List<ValidationDiagnostic> diagnostics) {
        java.util.LinkedHashMap<String, List<ValidationDiagnostic>> groups = new java.util.LinkedHashMap<>();
        for (ValidationDiagnostic d : diagnostics) {
            groups.computeIfAbsent(d.code() + "\u0000" + d.location().relativePath(), k -> new ArrayList<>()).add(d);
        }
        List<MutableComponent> out = new ArrayList<>();
        groups.values().forEach(group -> out.add(row(group)));
        return out;
    }

    /**
     * Two short lines per entry: the code (click: its page) and the file name, then the start of the message.
     * Hovering shows everything: where exactly, the whole message and how to fix it.
     */
    private static MutableComponent row(List<ValidationDiagnostic> group) {
        ValidationDiagnostic d = group.get(0);
        ChatFormatting color = switch (d.severity()) {
            case ERROR -> ChatFormatting.RED;
            case WARNING -> ChatFormatting.YELLOW;
            default -> ChatFormatting.AQUA;
        };
        MutableComponent hover = Component.empty();
        for (int k = 0; k < group.size(); k++) {
            ValidationDiagnostic g = group.get(k);
            if (k > 0) {
                hover.append("\n\n");
            }
            hover.append(Component.literal(where(g)).withStyle(ChatFormatting.GRAY)).append("\n")
                    .append(Component.literal(g.message()).withStyle(ChatFormatting.WHITE));
            g.suggestion().ifPresent(s -> hover.append("\n").append(tr("report.fix", "How to fix: %s", s).withStyle(ChatFormatting.GREEN)));
        }
        MutableComponent code = Component.literal(d.code()).withStyle(style -> style.withColor(color).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/foundry docs " + d.code()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, tr("report.docs", "Open the page about %s", d.code()))));
        String file = d.location().relativePath();
        file = file.substring(file.lastIndexOf('/') + 1);
        String summary = group.size() == 1 ? d.message() : tr("report.grouped", "%s notices, hover to read them", group.size()).getString();
        MutableComponent text = Component.literal(shorten(summary, LINE_CHARS)).withStyle(style -> style.withColor(ChatFormatting.WHITE)
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover)));
        MutableComponent name = Component.literal(" " + shorten(file, LINE_CHARS - d.code().length() - 1)).withStyle(style -> style
                .withColor(ChatFormatting.GRAY).withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover)));
        return Component.literal("\n ").append(code).append(name).append(Component.literal("\n   ")).append(text);
    }

    private static String where(ValidationDiagnostic d) {
        var at = d.location();
        StringBuilder where = new StringBuilder(at.relativePath());
        if (at.line() > 0) {
            where.append(':').append(at.line()).append(':').append(at.column());
        }
        if (at.fieldPath() != null && !at.fieldPath().isEmpty()) {
            where.append(' ').append(at.fieldPath());
        }
        d.origin().ifPresent(o -> where.append(" (").append(o.name().toLowerCase(Locale.ROOT).replace('_', ' ')).append(')'));
        return where.toString();
    }

    /** The text cut at a word near {@code max} characters, with an ellipsis. */
    static String shorten(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max - 1);
        return (cut > max / 2 ? text.substring(0, cut) : text.substring(0, max - 1)) + "\u2026";
    }

    static int reportWrite(CommandSourceStack source) {
        Path root = RuntimeSnapshotHolder.packRoot();
        if (root == null) {
            source.sendFailure(tr("export.no_pack", "Foundry Apparatus definitions were not loaded; there is no pack folder to write to."));
            return 0;
        }
        MinecraftServer server = source.getServer();
        List<ValidationDiagnostic> diagnostics = current();
        SafePackFileWriter.Result result = new SafePackFileWriter(root, AUDIT::info).write(REPORT_FILE,
                DiagnosticReportFormatter.formatJsonReport(diagnostics), true,
                new SafePackFileWriter.Requester(source.getTextName(), source.isPlayer(), server.isDedicatedServer(),
                        dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().serverWriteEnabled()));
        switch (result.outcome()) {
            case WRITTEN -> {
                MutableComponent message = UtilityCommands.title(tr("report.written", "Report written")).append(counts(diagnostics))
                        .append(UtilityCommands.line(tr("report.file", "%s", root.relativize(result.path()).toString().replace('\\', '/'))));
                source.sendSuccess(() -> message, true);
                return 1;
            }
            case REJECTED_DEDICATED_SERVER_DISABLED -> source.sendFailure(tr("export.dedicated",
                    "Players cannot write files on a dedicated server. Run the command from the server console."));
            default -> source.sendFailure(tr("export.failed", "The file could not be written: %s", result.detail()));
        }
        return 0;
    }

    /** Reads and validates the whole pack folder off the server thread, applying nothing; the result feeds {@code /foundry report}. */
    static int validate(CommandSourceStack source) {
        Path root = RuntimeSnapshotHolder.packRoot();
        var environment = RuntimeSnapshotHolder.startupEnvironment();
        if (root == null || environment.isEmpty()) {
            source.sendFailure(tr("export.no_pack", "Foundry Apparatus definitions were not loaded; there is no pack folder to write to."));
            return 0;
        }
        MinecraftServer server = source.getServer();
        long generation = RuntimeSnapshotHolder.active().map(RuntimeSnapshotHolder.Active::generation).orElse(-1L);
        source.sendSuccess(() -> UtilityCommands.title(tr("validate.started", "Validating the pack folder...")), false);
        CompletableFuture.supplyAsync(() -> new FoundryPackLoader().loadStartup(root, environment.get(), DefensiveLimits.defaults()))
                .whenComplete((snapshot, error) -> server.execute(() -> {
                    if (error != null) {
                        source.sendFailure(tr("validate.failed", "Validation failed: %s", String.valueOf(error.getMessage())));
                        return;
                    }
                    lastValidation = new Validation(List.copyOf(snapshot.diagnostics()), generation);
                    MutableComponent message = UtilityCommands.title(tr("validate.done", "Validation finished")).append(counts(snapshot.diagnostics()))
                            .append(UtilityCommands.line(tr("validate.detail", "%s definitions and %s recipes read in %s ms. Nothing was applied.",
                                    snapshot.startup().entries().size(), snapshot.reloadable().recipes().size(), snapshot.metrics().durationMillis())))
                            .append(Component.literal("\n  ")).append(ChatText.action(tr("validate.report", "show report"), ClickEvent.Action.RUN_COMMAND,
                                    "/foundry report", tr("validate.report.hover", "List every diagnostic")));
                    source.sendSuccess(() -> message, false);
                }));
        return 1;
    }

    // ------------------------------------------------------------------------------------------ machines

    static int inspect(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<BlockPos> pos = UtilityCommands.lookedAt(player);
        Optional<ApparatusInstance> found = pos.flatMap(p -> UtilityCommands.machineAt(player, p));
        if (found.isEmpty() && player.getMainHandItem().getItem() instanceof dev.affonso.foundryapparatus.mod.item.ApparatusItem item) {
            // Not looking at a machine: the item machine in the main hand.
            found = dev.affonso.foundryapparatus.mod.item.ItemMachines.resolve(player.serverLevel(), player.getMainHandItem(), item.machineId())
                    .flatMap(dev.affonso.foundryapparatus.mod.item.ItemMachine::instance);
        }
        if (found.isEmpty()) {
            if (pos.isPresent() && player.level().getBlockState(pos.get()).getBlock() instanceof dev.affonso.foundryapparatus.mod.lifecycle.PlaceholderBlock) {
                source.sendFailure(tr("inspect.placeholder", "FA-RT-001: this is a placeholder kept for content whose definition is gone. See /foundry purge-missing."));
                return 0;
            }
            source.sendFailure(tr("inspect.no_machine", "Look at a machine, or hold an item machine in your main hand."));
            return 0;
        }
        ApparatusInstance m = found.get();
        MutableComponent out = UtilityCommands.title(Component.literal(m.definitionId().toString()));
        out.append(ChatText.line(tr("inspect.state", "State:")).append(ChatText.value(m.state().name().toLowerCase(Locale.ROOT)
                + (m.reasonCode().name().equals("NONE") ? "" : " · " + m.reasonCode().name().toLowerCase(Locale.ROOT).replace('_', ' '))
                + m.reasonStorageId().map(s -> " [" + s + "]").orElse("")
                + (m.isDormant() ? " · dormant" : "")
                + (m.definition().carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier
                        ? (m.isFormed() ? " · formed" : " · not formed") : ""))));
        m.activeRecipe().ifPresent(r -> out.append(ChatText.line(tr("inspect.recipe", "Recipe:")).append(ChatText.value(r.recipeId()
                + " · " + r.elapsed() + " / " + r.duration() + " ticks"
                + (r.batchCount() > 1 ? " · " + r.batchCount() + " batches" : "")
                + (r.overclockTier() > 0 ? " · overclock tier " + r.overclockTier() : "")))));
        for (ResourceStorage storage : m.storages().values()) {
            out.append(ChatText.line(Component.literal(storage.storageId() + ":")).append(ChatText.value(balance(storage))));
        }
        m.preservedStorages().keySet().forEach(id -> out.append(ChatText.line(tr("inspect.preserved", "Preserved:"))
                .append(ChatText.value(id + " (kept from an earlier definition)"))));
        var mods = m.modifiers();
        if (!mods.equals(dev.affonso.foundryapparatus.core.runtime.scaling.ScalingProfile.IDENTITY)) {
            out.append(ChatText.line(tr("inspect.upgrades", "Upgrades:")).append(ChatText.value(String.format(Locale.ROOT,
                    "speed ×%.2f · energy ×%.2f · chance +%.1f · up to %d batches", mods.speed(), mods.energy(), mods.bonusChance(),
                    mods.maxParallelism()))));
        }
        out.append(ChatText.line(tr("inspect.owner", "Owner:")).append(ChatText.value(m.ownerUuid().map(uuid -> {
            var profile = source.getServer().getProfileCache() == null ? Optional.<com.mojang.authlib.GameProfile>empty()
                    : source.getServer().getProfileCache().get(uuid);
            return profile.map(com.mojang.authlib.GameProfile::getName).orElse(uuid.toString());
        }).orElse("none"))));
        if (m.isReadOnlyProtected()) {
            out.append(Component.literal("\n  ").append(tr("inspect.protected",
                    "Protected: saved by a newer version of the mod, so it is kept read-only and cannot be broken.").withStyle(ChatFormatting.YELLOW)));
        }
        return UtilityCommands.send(source, out, 1);
    }

    private static String balance(ResourceStorage storage) {
        return switch (storage) {
            case ItemResourceStorage items -> {
                List<String> stacks = new ArrayList<>();
                for (int i = 0; i < items.slotCount(); i++) {
                    items.slot(i).ifPresent(s -> stacks.add(s.count() + " × " + s.variant().id()));
                }
                yield stacks.isEmpty() ? "empty" : String.join(", ", stacks);
            }
            case FluidResourceStorage fluid -> fluid.fluid().map(f -> f.id() + " ").orElse("") + fluid.droplets() / FluidUnits.DROPLETS_PER_MB
                    + " / " + fluid.capacityDroplets() / FluidUnits.DROPLETS_PER_MB + " mB";
            case EnergyResourceStorage energy -> String.format(Locale.ROOT, "%,d / %,d FE", energy.stored(), energy.capacity());
            case XpResourceStorage xp -> String.format(Locale.ROOT, "%,d / %,d points", xp.points(), xp.capacity());
            case RedstoneResourceStorage redstone -> "receives " + redstone.receivedPower() + " · emits " + redstone.emittedPower();
            case dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage addon -> addon.substance().map(id -> id + " ").orElse("")
                    + String.format(Locale.ROOT, "%,d / %,d", addon.amount(), addon.capacity());
            default -> storage.isEmpty() ? "empty" : "holds something";
        };
    }

    static int give(CommandSourceStack source, String raw, boolean filled) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ResourceLocation id = ResourceLocation.tryParse(raw.trim());
        Item item = id == null ? Items.AIR : BuiltInRegistries.ITEM.get(id);
        boolean machine = id != null && RuntimeSnapshotHolder.active().flatMap(a -> a.machine(Identifier.of(id.getNamespace(), id.getPath()))).isPresent();
        if (!machine || item == Items.AIR) {
            source.sendFailure(tr("give.unknown", "Not a loaded machine with an item: %s", raw.trim()));
            return 0;
        }
        ItemStack stack = new ItemStack(item);
        if (filled) {
            Identifier machineId = Identifier.of(id.getNamespace(), id.getPath());
            RuntimeSnapshotHolder.Active active = RuntimeSnapshotHolder.active().orElseThrow();
            dev.affonso.foundryapparatus.core.model.ApparatusDefinition definition = active.machine(machineId).orElseThrow();
            ApparatusInstance copy = active.engine().createInstance(definition, active.generation(),
                    dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks.NONE, Optional.empty());
            fill(copy, active.index().all(machineId), player.level().registryAccess());
            java.util.Map<String, Object> tree = new java.util.LinkedHashMap<>(copy.saveTree(
                    net.minecraft.SharedConstants.getCurrentVersion().getDataVersion().getVersion()));
            tree.remove(dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec.OWNER_UUID); // whoever places or uses it owns it
            net.minecraft.nbt.CompoundTag state = dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt.encode(tree, player.level().registryAccess());
            int limit = dev.affonso.foundryapparatus.mod.item.ItemMachine.stateLimit(machineId);
            if (state.sizeInBytes() > limit) {
                source.sendFailure(tr("give.too_large", "Filled, %s would hold %s bytes, over the %s byte limit of a machine item.",
                        raw.trim(), state.sizeInBytes(), limit));
                return 0;
            }
            stack.set(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE,
                    net.minecraft.world.item.component.CustomData.of(state));
            stack.set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 1); // like a broken machine that keeps its contents
        }
        Component name = stack.getHoverName();
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false);
        }
        source.sendSuccess(() -> UtilityCommands.title(filled ? tr("give.done_filled", "Gave %s, filled", name)
                : tr("give.done", "Gave %s", name)), true);
        return 1;
    }

    /**
     * Fills the machine's input storages to capacity for testing ({@code /foundry give <machine> filled}): energy and
     * experience to capacity; fluid and item storages with the first fluid or item, among the machine's recipe inputs, that
     * they accept (water for a fluid storage no recipe fills). Output storages ({@code direction: out}) stay empty so the
     * first recipe can run; redstone storages are left alone, and an item storage that no recipe input fits stays empty.
     */
    static void fill(ApparatusInstance machine, List<dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe> recipes,
            net.minecraft.core.HolderLookup.Provider registries) {
        List<String> fluids = new ArrayList<>();
        List<String> items = new ArrayList<>();
        for (var recipe : recipes) {
            for (var entry : recipe.recipe().inputs()) {
                if (entry.resource().isEmpty() || entry.resource().get().tag()) {
                    continue;
                }
                String rid = entry.resource().get().id().toString();
                if (entry.type().toString().equals("foundry_apparatus:fluid") && !fluids.contains(rid)) {
                    fluids.add(rid);
                } else if (entry.type().toString().equals("foundry_apparatus:item") && !items.contains(rid)) {
                    items.add(rid);
                }
            }
        }
        if (!fluids.contains("minecraft:water")) {
            fluids.add("minecraft:water");
        }
        for (ResourceStorage storage : machine.storages().values()) {
            if (storage.direction() == dev.affonso.foundryapparatus.core.model.StorageSlotSpec.Direction.OUT) {
                continue; // outputs stay empty, or the first recipe would have nowhere to put its result
            }
            switch (storage) {
                case dev.affonso.foundryapparatus.core.runtime.storage.EnergyResourceStorage e -> e.insert(Long.MAX_VALUE, false);
                case dev.affonso.foundryapparatus.core.runtime.storage.XpResourceStorage x -> x.insert(Long.MAX_VALUE, false);
                case dev.affonso.foundryapparatus.core.runtime.storage.FluidResourceStorage f -> {
                    for (String fluid : fluids) {
                        ResourceLocation rl = ResourceLocation.tryParse(fluid);
                        if (rl != null && BuiltInRegistries.FLUID.containsKey(rl)
                                && f.insert(dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants.toVariant(BuiltInRegistries.FLUID.get(rl)), Long.MAX_VALUE, false) > 0) {
                            break;
                        }
                    }
                }
                case dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage i -> {
                    for (String it : items) {
                        ResourceLocation rl = ResourceLocation.tryParse(it);
                        if (rl != null && BuiltInRegistries.ITEM.containsKey(rl)
                                && i.insert(dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants.toVariant(new ItemStack(BuiltInRegistries.ITEM.get(rl)), registries), Long.MAX_VALUE, false) > 0) {
                            break;
                        }
                    }
                }
                default -> {
                }
            }
        }
    }
}
