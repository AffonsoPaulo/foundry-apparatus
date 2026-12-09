package dev.affonso.foundryapparatus.mod.command;

import static dev.affonso.foundryapparatus.mod.command.ChatText.tr;

import com.google.gson.JsonElement;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.serialization.JsonOps;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsoncParser;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.ApparatusRuntimeEngine;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.machine.StructureMachine;
import dev.affonso.foundryapparatus.mod.machine.StructureMachines;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import net.minecraft.server.level.ServerLevel;
import dev.affonso.foundryapparatus.core.tooling.JsonSnippetFormatter;
import dev.affonso.foundryapparatus.core.validation.DiagnosticCatalog;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Utility inspection commands (ADR 0012, contract §2): what the player holds, looks at or stands in, as clickable lines
 * that copy a JSON snippet ready to paste into a definition. Level 0 commands only read the player's own state; level 2
 * commands read the world, tags, recipes and the pack. Everything is computed on demand and paginated (10 lines a page).
 */
public final class UtilityCommands {

    static final int PAGE = 10;
    private static final double REACH = 8;
    public static final String DOCS_BASE = "https://foundryapparatus.affonso.dev/docs/errors/";

    private UtilityCommands() {
    }

    private static final SuggestionProvider<CommandSourceStack> CODES = (context, builder) ->
            SharedSuggestionProvider.suggest(DiagnosticCatalog.bundled().entries().keySet(), builder);

    private static final SuggestionProvider<CommandSourceStack> MACHINES = (context, builder) ->
            SharedSuggestionProvider.suggest(RuntimeSnapshotHolder.active().map(a -> a.snapshot().startupModels().machines().keySet().stream()
                    .map(Identifier::toString).toList()).orElse(List.of()), builder);

    private static final List<String> TAG_REGISTRIES = List.of("item", "block", "fluid", "entity_type");

    /** Adds the utility subcommands to the root command. */
    public static void addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("hand")
                .executes(c -> hand(c.getSource()))
                .then(Commands.literal("tags").executes(c -> handTags(c.getSource())))
                .then(Commands.literal("components").executes(c -> handComponents(c.getSource()))));
        root.then(Commands.literal("inventory").executes(c -> inventory(c.getSource())));
        root.then(Commands.literal("fluid").executes(c -> fluid(c.getSource())));
        root.then(Commands.literal("where").executes(c -> where(c.getSource())));
        root.then(Commands.literal("docs").then(Commands.argument("code", StringArgumentType.word()).suggests(CODES)
                .executes(c -> docs(c.getSource(), StringArgumentType.getString(c, "code")))));
        for (String name : List.of("look", "block")) {
            root.then(Commands.literal(name).requires(s -> s.hasPermission(2)).executes(c -> look(c.getSource())));
        }
        root.then(Commands.literal("entity").requires(s -> s.hasPermission(2)).executes(c -> entity(c.getSource())));
        var tag = Commands.literal("tag").requires(s -> s.hasPermission(2));
        for (String registry : TAG_REGISTRIES) {
            tag.then(Commands.literal(registry).then(Commands.argument("tag", StringArgumentType.greedyString())
                    .suggests((c, b) -> SharedSuggestionProvider.suggest(registry(registry).getTagNames().map(t -> t.location().toString()), b))
                    .executes(c -> tag(c.getSource(), registry, StringArgumentType.getString(c, "tag")))));
        }
        root.then(tag);
        root.then(Commands.literal("recipes").requires(s -> s.hasPermission(2))
                .then(Commands.argument("machine", StringArgumentType.greedyString()).suggests(MACHINES)
                        .executes(c -> recipes(c.getSource(), StringArgumentType.getString(c, "machine")))));
        root.then(Commands.literal("recipe").requires(s -> s.hasPermission(2)).then(Commands.literal("why")
                .then(Commands.argument("id", StringArgumentType.greedyString())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(RuntimeSnapshotHolder.active().map(x -> x.index().recipes().stream()
                                .map(r -> r.id().toString()).toList()).orElse(List.of()), b))
                        .executes(c -> recipeWhy(c.getSource(), StringArgumentType.getString(c, "id"))))));
        root.then(Commands.literal("structure").requires(s -> s.hasPermission(2))
                .then(Commands.literal("check").executes(c -> structureCheck(c.getSource()))));
        root.then(Commands.literal("find").requires(s -> s.hasPermission(2))
                .then(Commands.argument("id", StringArgumentType.greedyString())
                        .executes(c -> find(c.getSource(), StringArgumentType.getString(c, "id")))));
    }

    // ------------------------------------------------------------------------------------------ output helpers

    /** {@code text} that copies {@code snippet} on click. */
    static MutableComponent copyable(MutableComponent text, String snippet) {
        return text.withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, snippet))
                .withHoverEvent(new net.minecraft.network.chat.HoverEvent(net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                        tr("copy.hover", "Click to copy:\n%s", snippet).withStyle(ChatFormatting.GRAY))));
    }

    static MutableComponent title(MutableComponent text) {
        return ChatText.header(text, ChatFormatting.WHITE);
    }

    /**
     * A line of copy buttons under a held item or fluid: its id, the JSON entry, the JSON entry for one item (or one
     * bucket), and the KubeJS and CraftTweaker forms.
     */
    static MutableComponent copyButtons(String id, String json, String jsonOne, String kubeJs, String craftTweaker) {
        String[][] buttons = {{"copy.id", "ID", id}, {"copy.json", "JSON", json}, {"copy.json_one", "JSON \u00d71", jsonOne},
                {"copy.kubejs", "KubeJS", kubeJs}, {"copy.crafttweaker", "CraftTweaker", craftTweaker}};
        MutableComponent out = Component.literal("\n  ");
        for (int i = 0; i < buttons.length; i++) {
            if (i > 0) {
                out.append(Component.literal(" "));
            }
            out.append(ChatText.action(tr(buttons[i][0], buttons[i][1]), ClickEvent.Action.COPY_TO_CLIPBOARD, buttons[i][2],
                    tr("copy.hover", "Click to copy:\n%s", buttons[i][2]).withStyle(ChatFormatting.GRAY)));
        }
        return out;
    }

    /** One copyable line: {@code label value}. */
    private static MutableComponent row(String value, String snippet) {
        return Component.literal("\n  ").append(copyable(ChatText.value(value), snippet));
    }

    static int send(CommandSourceStack source, MutableComponent message, int lines) {
        source.sendSuccess(() -> message, false);
        return Math.max(1, lines);
    }

    /** A page of {@code rows} with a footer when there are more; {@code page} counts from 1. */
    static MutableComponent paged(MutableComponent header, List<MutableComponent> rows, int page, String command) {
        int pages = Math.max(1, (rows.size() + PAGE - 1) / PAGE);
        int current = Math.max(1, Math.min(page, pages));
        MutableComponent out = header.copy();
        rows.subList((current - 1) * PAGE, Math.min(rows.size(), current * PAGE)).forEach(out::append);
        if (pages > 1) {
            // its own line: [◀ previous]  Page 1 of 2  [next ▶]
            out.append(Component.literal("\n "));
            if (current > 1) {
                out.append(ChatText.action(tr("page.previous", "\u25c0 previous"), ClickEvent.Action.RUN_COMMAND, command + " " + (current - 1),
                        tr("page.previous.hover", "Show the previous page"))).append(Component.literal("  "));
            }
            out.append(tr("page", "Page %s of %s", current, pages).withStyle(ChatFormatting.GRAY));
            if (current < pages) {
                out.append(Component.literal("  ")).append(ChatText.action(tr("page.next", "next \u25b6"), ClickEvent.Action.RUN_COMMAND,
                        command + " " + (current + 1), tr("page.next.hover", "Show the next page")));
            }
        }
        return out;
    }

    private static Identifier id(ResourceLocation location) {
        return Identifier.of(location.getNamespace(), location.getPath());
    }

    private static ItemStack held(ServerPlayer player) {
        return player.getMainHandItem().isEmpty() ? player.getOffhandItem() : player.getMainHandItem();
    }

    private static int nothing(CommandSourceStack source, String key, String fallback) {
        source.sendFailure(tr(key, fallback));
        return 0;
    }

    // ------------------------------------------------------------------------------------------ level 0

    static int hand(CommandSourceStack source) throws CommandSyntaxException {
        ItemStack stack = held(source.getPlayerOrException());
        if (stack.isEmpty()) {
            return nothing(source, "hand.empty", "Your hands are empty.");
        }
        Identifier item = id(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        int count = stack.getCount();
        String snippet = JsonSnippetFormatter.item(item, count);
        return send(source, title(tr("hand.title", "Held item")).append(row(item + " × " + count, snippet))
                .append(copyButtons(item.toString(), snippet, JsonSnippetFormatter.item(item, 1), JsonSnippetFormatter.kubeJsItem(item, count),
                        JsonSnippetFormatter.craftTweakerItem(item, count))), 1);
    }

    static int handTags(CommandSourceStack source) throws CommandSyntaxException {
        ItemStack stack = held(source.getPlayerOrException());
        if (stack.isEmpty()) {
            return nothing(source, "hand.empty", "Your hands are empty.");
        }
        List<MutableComponent> rows = stack.getTags().map(t -> id(t.location())).sorted((a, b) -> a.toString().compareTo(b.toString()))
                .map(t -> row("#" + t, JsonSnippetFormatter.tag(JsonSnippetFormatter.ITEM_TYPE, t, stack.getCount()))).toList();
        if (rows.isEmpty()) {
            return nothing(source, "hand.no_tags", "The held item has no tags.");
        }
        MutableComponent out = title(tr("hand.tags.title", "Tags of the held item (%s)", rows.size()));
        rows.forEach(out::append); // tags of one item are few: no pages
        return send(source, out, rows.size());
    }

    static int handComponents(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ItemStack stack = held(player);
        if (stack.isEmpty()) {
            return nothing(source, "hand.empty", "Your hands are empty.");
        }
        Map<String, String> components = components(stack, player);
        Identifier item = id(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        String snippet = JsonSnippetFormatter.item(item, stack.getCount(), components);
        MutableComponent out = title(tr("hand.components.title", "Data components of the held item"))
                .append(row(item + " × " + stack.getCount(), snippet));
        if (components.isEmpty()) {
            out.append(Component.literal("\n  ").append(tr("hand.components.none", "No components besides the defaults.").withStyle(ChatFormatting.GRAY)));
        }
        components.forEach((key, value) -> out.append(Component.literal("\n  ").append(Component.literal(key + " ").withStyle(ChatFormatting.GRAY))
                .append(ChatText.value(value.length() > 80 ? value.substring(0, 77) + "..." : value))));
        return send(source, out, 1 + components.size());
    }

    /** The components that differ from the item's defaults, each encoded as JSON (what {@code /give} accepts). */
    static Map<String, String> components(ItemStack stack, ServerPlayer player) {
        Map<String, String> out = new LinkedHashMap<>();
        var ops = player.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        for (TypedDataComponent<?> component : stack.getComponentsPatch().entrySet().stream()
                .filter(e -> e.getValue().isPresent()).map(e -> typed(e.getKey(), e.getValue().get())).toList()) {
            ResourceLocation key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(component.type());
            if (key == null || component.type().codec() == null) {
                continue; // a component that is never saved has no JSON form
            }
            component.encodeValue(ops).result().map(JsonElement::toString).ifPresent(json -> out.put(key.toString(), json));
        }
        return out;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static TypedDataComponent<?> typed(net.minecraft.core.component.DataComponentType type, Object value) {
        return new TypedDataComponent(type, value);
    }

    static int inventory(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Map<Identifier, Long> counts = new LinkedHashMap<>();
        for (ItemStack stack : player.getInventory().items) {
            if (!stack.isEmpty()) {
                counts.merge(id(BuiltInRegistries.ITEM.getKey(stack.getItem())), (long) stack.getCount(), Long::sum);
            }
        }
        if (counts.isEmpty()) {
            return nothing(source, "inventory.empty", "Your inventory is empty.");
        }
        String snippet = JsonSnippetFormatter.ingredients(new ArrayList<>(counts.entrySet()));
        MutableComponent out = title(tr("inventory.title", "Inventory as recipe inputs (%s items)", counts.size()))
                .append(Component.literal("\n  ").append(ChatText.action(tr("inventory.copy", "copy all"), ClickEvent.Action.COPY_TO_CLIPBOARD,
                        snippet, tr("inventory.copy.hover", "Copy every item as an inputs array"))));
        counts.forEach((item, count) -> out.append(row(item + " × " + count, JsonSnippetFormatter.item(item, count))));
        return send(source, out, counts.size());
    }

    static int fluid(CommandSourceStack source) throws CommandSyntaxException {
        ItemStack stack = held(source.getPlayerOrException());
        var fluid = dev.affonso.foundryapparatus.platform.PlatformServices.get().fluidIn(stack);
        if (fluid.isEmpty()) {
            return nothing(source, "fluid.none", "The held item holds no fluid.");
        }
        Identifier id = id(BuiltInRegistries.FLUID.getKey(fluid.get().getKey()));
        long amount = fluid.get().getValue();
        String snippet = JsonSnippetFormatter.fluid(id, amount);
        return send(source, title(tr("fluid.title", "Held fluid")).append(row(id + " · " + amount + " mB", snippet))
                .append(copyButtons(id.toString(), snippet, JsonSnippetFormatter.fluid(id, 1000), JsonSnippetFormatter.kubeJsFluid(id, amount),
                        JsonSnippetFormatter.craftTweakerFluid(id, amount))), 1);
    }

    static int where(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        BlockPos pos = player.blockPosition();
        Identifier dimension = id(player.level().dimension().location());
        Identifier biome = player.level().getBiome(pos).unwrapKey().map(k -> id(k.location())).orElse(Identifier.parse("minecraft:plains"));
        String snippet = JsonSnippetFormatter.location(dimension, biome, pos.getX(), pos.getY(), pos.getZ());
        return send(source, title(tr("where.title", "Where you are"))
                .append(row(dimension + " · " + biome + " · " + pos.getX() + " " + pos.getY() + " " + pos.getZ(), snippet)), 1);
    }

    static int docs(CommandSourceStack source, String code) {
        String normalized = code.toUpperCase(Locale.ROOT);
        Optional<DiagnosticCatalog.Entry> entry = DiagnosticCatalog.bundled().find(normalized);
        if (entry.isEmpty()) {
            source.sendFailure(tr("docs.unknown", "Unknown diagnostic code: %s", code));
            return 0;
        }
        String slug = entry.get().docsSlug() == null || entry.get().docsSlug().isBlank() ? normalized.toLowerCase(Locale.ROOT) : entry.get().docsSlug();
        String url = DOCS_BASE + slug;
        return send(source, title(Component.literal(normalized)).append(Component.literal("\n  "))
                .append(ChatText.action(Component.literal(url), ClickEvent.Action.OPEN_URL, url, tr("docs.hover", "Open the page about this code"))), 1);
    }

    // ------------------------------------------------------------------------------------------ level 2

    static int look(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(REACH, 1.0f, true);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) {
            return nothing(source, "look.none", "You are not looking at a block.");
        }
        BlockPos pos = block.getBlockPos();
        BlockState state = player.level().getBlockState(pos);
        Identifier blockId = id(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
        Map<String, String> properties = new LinkedHashMap<>();
        for (Property<?> property : state.getProperties()) {
            properties.put(property.getName(), name(state, property));
        }
        MutableComponent out = title(tr("look.title", "Block at %s %s %s", pos.getX(), pos.getY(), pos.getZ()))
                .append(row(blockId.toString(), JsonSnippetFormatter.block(blockId, properties)));
        properties.forEach((k, v) -> out.append(row(k + "=" + v, JsonSnippetFormatter.block(blockId, Map.of(k, v)))));
        state.getTags().map(t -> id(t.location())).sorted((a, b) -> a.toString().compareTo(b.toString()))
                .forEach(t -> out.append(row("#" + t, JsonSnippetFormatter.tagReference(t))));
        if (!state.getFluidState().isEmpty()) {
            Identifier fluid = id(BuiltInRegistries.FLUID.getKey(state.getFluidState().getType()));
            out.append(row(tr("look.fluid", "fluid").getString() + " " + fluid, JsonSnippetFormatter.fluid(fluid, 1000)));
        }
        BlockEntity entity = player.level().getBlockEntity(pos);
        if (entity != null) {
            String nbt = entity.saveWithoutMetadata(player.registryAccess()).toString();
            out.append(Component.literal("\n  ").append(copyable(tr("look.nbt", "block entity data (%s characters)", nbt.length())
                    .withStyle(ChatFormatting.GRAY), nbt)));
        }
        return send(source, out, 1);
    }

    private static <T extends Comparable<T>> String name(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    static int entity(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getViewVector(1.0f).scale(REACH));
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, eye, end, new AABB(eye, end).inflate(1), e -> !e.isSpectator(), REACH * REACH);
        if (hit == null) {
            return nothing(source, "entity.none", "You are not looking at an entity.");
        }
        Entity target = hit.getEntity();
        Identifier type = id(BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()));
        List<String> tags = target.getType().builtInRegistryHolder().tags().map(t -> "#" + t.location()).toList();
        MutableComponent out = title(tr("entity.title", "Entity %s", target.getName().getString()))
                .append(row(type.toString(), JsonSnippetFormatter.entity(type, tags)));
        tags.stream().sorted().forEach(t -> out.append(Component.literal("\n  ").append(ChatText.value(t))));
        return send(source, out, 1);
    }

    private static Registry<?> registry(String name) {
        return switch (name) {
            case "item" -> BuiltInRegistries.ITEM;
            case "block" -> BuiltInRegistries.BLOCK;
            case "fluid" -> BuiltInRegistries.FLUID;
            default -> BuiltInRegistries.ENTITY_TYPE;
        };
    }

    static int tag(CommandSourceStack source, String registryName, String raw) {
        String[] parts = raw.trim().split(" ");
        int page = parts.length > 1 ? parse(parts[1]) : 1;
        ResourceLocation tag = ResourceLocation.tryParse(parts[0].startsWith("#") ? parts[0].substring(1) : parts[0]);
        if (tag == null) {
            source.sendFailure(tr("tag.invalid", "Not a tag id: %s", parts[0]));
            return 0;
        }
        List<Identifier> members = members(registry(registryName), tag);
        if (members.isEmpty()) {
            source.sendFailure(tr("tag.empty", "The %s tag #%s is empty or does not exist.", registryName, tag.toString()));
            return 0;
        }
        String type = registryName.equals("fluid") ? JsonSnippetFormatter.FLUID_TYPE : JsonSnippetFormatter.ITEM_TYPE;
        MutableComponent header = title(tr("tag.title", "#%s (%s, %s entries)", tag.toString(), registryName, members.size()))
                .append(row("#" + tag, registryName.equals("item") || registryName.equals("fluid")
                        ? JsonSnippetFormatter.tag(type, id(tag), registryName.equals("fluid") ? 1000 : 1)
                        : JsonSnippetFormatter.tagReference(id(tag))));
        List<MutableComponent> rows = members.stream().map(m -> row(m.toString(), switch (registryName) {
            case "item" -> JsonSnippetFormatter.item(m, 1);
            case "fluid" -> JsonSnippetFormatter.fluid(m, 1000);
            case "block" -> JsonSnippetFormatter.block(m, Map.of());
            default -> "\"" + m + "\"";
        })).toList();
        return send(source, paged(header, rows, page, "/foundry tag " + registryName + " " + tag), rows.size());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static List<Identifier> members(Registry registry, ResourceLocation tag) {
        TagKey key = TagKey.create(registry.key(), tag);
        Optional<net.minecraft.core.HolderSet.Named> set = registry.getTag(key);
        return set.map(s -> s.stream().map(h -> ((net.minecraft.core.Holder) h).unwrapKey().map(k -> id(((ResourceKey) k).location())))
                .flatMap(o -> ((Optional) o).stream()).map(Identifier.class::cast).sorted((a, b) -> a.toString().compareTo(b.toString()))
                .toList()).orElse(List.of());
    }

    static int parse(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    static int recipes(CommandSourceStack source, String raw) {
        String[] parts = raw.trim().split(" ");
        int page = parts.length > 1 ? parse(parts[1]) : 1;
        Optional<Identifier> machine = Identifier.tryParse(parts[0]);
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        if (machine.isEmpty() || active.isEmpty() || active.get().machine(machine.get()).isEmpty()) {
            source.sendFailure(tr("recipes.unknown", "Not a loaded machine: %s", parts[0]));
            return 0;
        }
        List<SourcedMachineRecipe> recipes = active.get().index().all(machine.get());
        MutableComponent header = title(tr("recipes.title", "Recipes of %s (%s)", machine.get().toString(), recipes.size()));
        if (recipes.isEmpty()) {
            return send(source, header.append(Component.literal("\n  ").append(tr("recipes.none", "No recipe targets this machine.")
                    .withStyle(ChatFormatting.GRAY))), 1);
        }
        List<MutableComponent> rows = recipes.stream().map(r -> Component.literal("\n  ").append(copyable(ChatText.value(r.id().toString()),
                "\"" + r.id() + "\"")).append(ChatText.separator()).append(Component.literal(origin(r)).withStyle(ChatFormatting.GRAY))).toList();
        return send(source, paged(header, rows, page, "/foundry recipes " + machine.get()), rows.size());
    }

    private static String origin(SourcedMachineRecipe recipe) {
        String origin = switch (recipe.origin()) {
            case PACK_FOLDER -> "pack folder";
            case DATAPACK -> "datapack";
            case KUBEJS -> "KubeJS";
            case CRAFTTWEAKER -> "CraftTweaker";
            case IMPORT -> "recipe import";
        };
        return recipe.sourceDescription().map(d -> origin + " (" + d + ")").orElse(origin);
    }

    static Optional<BlockPos> lookedAt(ServerPlayer player) {
        HitResult hit = player.pick(REACH, 1.0f, false);
        return hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK ? Optional.of(block.getBlockPos()) : Optional.empty();
    }

    /** The machine the player looks at: a single block, a multiblock controller, or any block of a formed structure. */
    static Optional<ApparatusInstance> machineAt(ServerPlayer player, BlockPos pos) {
        if (player.level().getBlockEntity(pos) instanceof ApparatusHostBlockEntity host) {
            return host.instance();
        }
        ServerLevel level = player.serverLevel();
        Optional<ApparatusInstance> structure = StructureMachines.of(level).covering(pos.asLong()).flatMap(StructureMachine::instance);
        if (structure.isPresent()) {
            return structure;
        }
        for (long owner : MultiblockWorlds.of(level).index().ownersAt(pos.asLong())) {
            if (level.getBlockEntity(BlockPos.of(owner)) instanceof ApparatusHostBlockEntity host) {
                return host.instance();
            }
        }
        return Optional.empty();
    }

    /** Why a recipe does not run in the machine the player looks at: each input that is missing, each output that does not fit. */
    static int recipeWhy(CommandSourceStack source, String raw) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<Identifier> id = Identifier.tryParse(raw.trim());
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        Optional<BlockPos> pos = lookedAt(player);
        Optional<ApparatusInstance> machine = pos.flatMap(p -> machineAt(player, p));
        if (machine.isEmpty() || active.isEmpty()) {
            return nothing(source, "recipe_why.no_machine", "Look at a machine first.");
        }
        Optional<SourcedMachineRecipe> recipe = id.flatMap(active.get().index()::find);
        Identifier machineId = machine.get().definitionId();
        MutableComponent out = title(tr("recipe_why.title", "%s in %s", raw.trim(), machineId.toString()));
        if (recipe.isEmpty()) {
            out.append(line(tr("recipe_why.not_loaded", "This recipe is not loaded. It may have been disabled: see /foundry report.")));
            return send(source, out, 1);
        }
        if (!active.get().index().all(machineId).contains(recipe.get())) {
            out.append(line(tr("recipe_why.other_machine", "This recipe is not for this machine. It runs in: %s",
                    String.join(", ", recipe.get().recipe().machines().stream().map(Identifier::toString).toList()))));
            return send(source, out, 1);
        }
        if (machine.get().activeRecipe().map(a -> a.recipeId().equals(recipe.get().id())).orElse(false)) {
            out.append(line(tr("recipe_why.running", "The machine is running this recipe right now.")));
            return send(source, out, 1);
        }
        ApparatusRuntimeEngine.Explanation why = active.get().engine().explain(machine.get(), recipe.get().recipe());
        if (why.canStart()) {
            out.append(line(tr("recipe_why.can_start", "Everything is there: the recipe starts on the machine's next check, unless another recipe comes first.")));
            return send(source, out, 1);
        }
        if (why.reason() == dev.affonso.foundryapparatus.core.runtime.StatusReasonCode.ENVIRONMENT_CONDITION_NOT_MET && why.problems().isEmpty()) {
            out.append(line(tr("recipe_why.condition", "Everything is there, but a condition of the recipe is not met (check the machine's variables).")));
            return send(source, out, 1);
        }
        for (RecipeExecutor.Problem problem : why.problems()) {
            String what = describe(problem.entry());
            String storage = problem.storageId().map(s -> " [" + s + "]").orElse("");
            out.append(line(problem.input()
                    ? tr("recipe_why.input", "Missing input%s: %s (%s)", storage, what, reason(problem.reason()))
                    : tr("recipe_why.output", "Output does not fit%s: %s (%s)", storage, what, reason(problem.reason()))));
        }
        if (why.problems().isEmpty()) {
            out.append(line(tr("recipe_why.together", "Each entry is fine on its own, but not all together (%s): two entries need the same resource or space.",
                    reason(why.reason()))));
        }
        return send(source, out, why.problems().size());
    }

    static MutableComponent line(MutableComponent text) {
        return Component.literal("\n  ").append(text.withStyle(ChatFormatting.GRAY));
    }

    private static String describe(dev.affonso.foundryapparatus.core.model.RecipeDefinition.ResourceEntry entry) {
        String resource = entry.resource().map(r -> r.tag() ? "#" + r.id() : r.id().toString()).orElse(entry.type().path());
        return entry.amount() + " × " + resource;
    }

    private static String reason(dev.affonso.foundryapparatus.core.runtime.StatusReasonCode reason) {
        return reason.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** What keeps the multiblock the player looks at from forming: every wrong block of the closest orientation. */
    static int structureCheck(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        Optional<BlockPos> pos = lookedAt(player);
        ServerLevel level = player.serverLevel();
        if (pos.isEmpty()) {
            return nothing(source, "look.none", "You are not looking at a block.");
        }
        var manager = MultiblockWorlds.of(level);
        for (long owner : manager.index().ownersAt(pos.get().asLong())) {
            Optional<Identifier> formed = manager.assembly(owner).map(a -> a.machineId());
            if (formed.isPresent()) {
                return send(source, title(tr("structure.formed", "%s is formed", formed.get().toString())), 1);
            }
        }
        if (!(level.getBlockEntity(pos.get()) instanceof MultiblockHostBlockEntity host)) {
            return nothing(source, "structure.no_controller",
                    "Look at the controller of a multiblock, or at any block of a formed structure.");
        }
        var report = manager.report(pos.get().asLong(), host.definitionId(), dev.affonso.foundryapparatus.core.multiblock.MismatchReport.MAX_SHOWN);
        dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnostics.afterCheck(player, level, pos.get().asLong(), host.definitionId(), report);
        if (!report.shown().isEmpty()) { // the same build guide as a click on the controller
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.toggle(player, level, pos.get().asLong(), host.definitionId());
        }
        List<dev.affonso.foundryapparatus.core.multiblock.FormationFailure> problems = report.shown();
        MutableComponent header = title(tr("structure.title", "Structure of %s", host.definitionId().toString()));
        if (problems.isEmpty()) {
            return send(source, header.append(line(host.isFormed() ? tr("structure.formed_line", "Formed.")
                    : tr("structure.complete", "Complete. Use the controller to form it (with the assembly tool, if the machine needs one)."))), 1);
        }
        List<MutableComponent> rows = problems.stream().map(f -> {
            BlockPos at = BlockPos.of(f.pos());
            String where = at.getX() + " " + at.getY() + " " + at.getZ();
            MutableComponent text = switch (f.reason()) {
                case PATTERN_MISMATCH -> tr("structure.wrong", "%s: expected %s, found %s", where, f.expected(), f.found());
                case CHUNK_NOT_LOADED -> tr("structure.unloaded", "%s: in an unloaded area", where);
                case OVERLAPPING_MULTIBLOCK -> tr("structure.overlap", "%s: already part of %s", where, f.found());
                case WALL_SHARING_NOT_ALLOWED -> tr("structure.wall_sharing", "%s: part of %s, and only one of the two machines shares walls",
                        where, f.found());
                case EXCLUSIVE_POSITION_OWNED -> tr("structure.exclusive", "%s: a controller or hatch of %s, never shared", where, f.found());
                case COMPONENT_DISABLED -> tr("structure.disabled", "This machine is disabled");
                case MISSING_ASSEMBLY_TOOL -> tr("structure.tool", "Needs %s", f.expected());
            };
            return Component.literal("\n  ").append(copyable(text.withStyle(ChatFormatting.WHITE), where));
        }).toList();
        return send(source, paged(header.append(line(tr("structure.count", "%s block(s) to fix, closest orientation first:", report.total()))),
                rows, 1, "/foundry structure check"), rows.size());
    }

    /** Where an id appears in the pack folder's definitions: file and JSON pointer, read on demand. */
    static int find(CommandSourceStack source, String raw) {
        String[] parts = raw.trim().split(" ");
        int page = parts.length > 1 ? parse(parts[1]) : 1;
        String needle = parts[0].startsWith("#") ? parts[0].substring(1) : parts[0];
        List<Usage> usages = usages(RuntimeSnapshotHolder.packRoot(), needle);
        MutableComponent header = title(tr("find.title", "Uses of %s (%s)", needle, usages.size()));
        if (usages.isEmpty()) {
            return send(source, header.append(Component.literal("\n  ").append(tr("find.none", "Not used in the pack folder's definitions.")
                    .withStyle(ChatFormatting.GRAY))), 1);
        }
        List<MutableComponent> rows = usages.stream().map(u -> row(u.file() + " " + u.pointer(), u.file() + "#" + u.pointer())).toList();
        return send(source, paged(header, rows, page, "/foundry find " + needle), rows.size());
    }

    record Usage(String file, String pointer) {
    }

    /** Every string value equal to {@code id} (or {@code #id}) in the pack folder's JSON files, in path order. */
    static List<Usage> usages(Path root, String id) {
        List<Usage> out = new ArrayList<>();
        if (root == null || !Files.isDirectory(root)) {
            return out;
        }
        try (Stream<Path> files = Files.walk(root, 8)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".json") && !p.startsWith(root.resolve("exports"))).sorted().toList()) {
                String relative = root.relativize(file).toString().replace('\\', '/');
                if (relative.startsWith("assets/") || relative.startsWith(".")) {
                    continue;
                }
                JsoncParser.ParseResult parsed = JsoncParser.parse(relative, Files.readAllBytes(file), 64);
                parsed.value().ifPresent(value -> walk(value, "", id, relative, out));
            }
        } catch (IOException e) {
            // an unreadable folder lists what was found so far
        }
        return out;
    }

    private static void walk(JsonValue value, String pointer, String id, String file, List<Usage> out) {
        switch (value) {
            case JsonValue.JsonString s -> {
                if (s.value().equals(id) || s.value().equals("#" + id)) {
                    out.add(new Usage(file, pointer.isEmpty() ? "/" : pointer));
                }
            }
            case JsonValue.JsonObject o -> o.members().forEach((key, member) -> {
                if (key.equals(id)) {
                    out.add(new Usage(file, pointer + "/" + key));
                }
                walk(member.value(), pointer + "/" + key.replace("~", "~0").replace("/", "~1"), id, file, out);
            });
            case JsonValue.JsonArray a -> {
                for (int i = 0; i < a.elements().size(); i++) {
                    walk(a.elements().get(i), pointer + "/" + i, id, file, out);
                }
            }
            default -> {
            }
        }
    }
}
