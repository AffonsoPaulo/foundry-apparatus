package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.viewer.PlayerFacingInteractions;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import dev.affonso.foundryapparatus.core.integration.viewer.LogicLabels;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.ActionSummary;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.ConditionSummary;
import dev.affonso.foundryapparatus.core.runtime.logic.WorldInteractionExporter.WorldInteractionDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;

/**
 * A world interaction as a player reads it (spec 004 T048), laid out once for JEI and EMI alike: what to do (the item
 * and the machine as real slots), the conditions they can see, and what happens in the world, each result with real
 * items (hover and click open their recipes), its chance and its delay. The pack's {@code viewer} block adds a title,
 * lines of its own, steps it wants shown and highlighted items.
 */
public final class InteractionLayout {

    /** What a slot stands for: the viewer's ingredient role. */
    public enum Role {
        INPUT, CATALYST, OUTPUT
    }

    public record Slot(int x, int y, List<ItemStack> stacks, Role role) {
    }

    public record Text(int x, int y, FormattedCharSequence text, int color) {
    }

    public record Layout(List<Slot> slots, List<Text> texts, List<int[]> icons, int height) {
    }

    static final int COLOR = 0xFF404040;
    static final int MUTED = 0xFF707070;
    static final int ROW = 18;

    private static final Map<WorldInteractionDescriptor, Layout> CACHE = new WeakHashMap<>();

    private InteractionLayout() {
    }

    public static synchronized Layout of(WorldInteractionDescriptor d) {
        return CACHE.computeIfAbsent(d, InteractionLayout::build);
    }

    public static void draw(GuiGraphics g, WorldInteractionDescriptor d) {
        Font font = Minecraft.getInstance().font;
        Layout layout = of(d);
        for (Text t : layout.texts()) {
            g.drawString(font, t.text(), t.x(), t.y(), t.color(), false);
        }
        for (int[] at : layout.icons()) {
            ViewerExtras.drawMachineIcon(g, at[0], at[1]);
        }
    }

    // ------------------------------------------------------------------------------------------ build

    private static Layout build(WorldInteractionDescriptor d) {
        Font font = Minecraft.getInstance().font;
        int width = ViewerExtras.WIDTH;
        List<Slot> slots = new ArrayList<>();
        List<Text> texts = new ArrayList<>();
        List<int[]> machineIcons = new ArrayList<>();
        int y = 0;
        var viewer = d.viewer();
        if (viewer.title().isPresent()) {
            texts.add(new Text(0, y, text(viewer.title().get()).copy().withStyle(ChatFormatting.BOLD).getVisualOrderText(), COLOR));
            y += ViewerExtras.LINE + 2;
        }
        // what to do: [item] [machine] sentence
        int x = 0;
        List<ItemStack> trigger = triggerStacks(d);
        if (!trigger.isEmpty()) {
            slots.add(new Slot(x, y, trigger, Role.INPUT));
            x += ROW + 2;
        }
        ItemStack machine = ViewerExtras.machineStack(d.machine());
        if (machine.isEmpty()) {
            machineIcons.add(new int[] {x + 1, y + 1}); // a controllerless structure: the machine icon instead of a slot
        } else {
            slots.add(new Slot(x, y, List.of(machine), Role.CATALYST));
        }
        x += ROW + 4;
        List<FormattedCharSequence> sentence = font.split(triggerSentence(d, !trigger.isEmpty()), width - x);
        for (int i = 0; i < Math.min(2, sentence.size()); i++) {
            texts.add(new Text(x, y + (sentence.size() == 1 ? 5 : i * 9), sentence.get(i), COLOR));
        }
        y += ROW + 3;
        for (String line : viewer.lines()) {
            for (FormattedCharSequence part : font.split(text(line), width)) {
                texts.add(new Text(0, y, part, COLOR));
                y += ViewerExtras.LINE;
            }
        }
        for (ConditionSummary c : PlayerFacingInteractions.visibleConditions(d)) {
            for (FormattedCharSequence part : font.split(condition(c), width)) {
                texts.add(new Text(0, y, part, MUTED));
                y += ViewerExtras.LINE;
            }
        }
        // what happens
        for (ActionSummary a : PlayerFacingInteractions.visibleActions(d)) {
            y += 1;
            int ax = 0;
            List<List<ItemStack>> icons = icons(a);
            for (int i = 0; i < icons.size(); i++) {
                if (i > 0) {
                    texts.add(new Text(ax, y + 5, Component.literal("→").getVisualOrderText(), COLOR));
                    ax += 10;
                }
                slots.add(new Slot(ax, y, icons.get(i), Role.OUTPUT));
                ax += ROW + 2;
            }
            Component label = result(a, d);
            List<FormattedCharSequence> parts = font.split(label, width - ax - 2);
            int lines = Math.min(2, parts.size());
            int top = icons.isEmpty() ? y : y + (lines == 1 ? 5 : 0);
            for (int i = 0; i < lines; i++) {
                texts.add(new Text(ax + 2, top + i * 9, parts.get(i), COLOR));
            }
            y += icons.isEmpty() ? lines * ViewerExtras.LINE : Math.max(ROW, lines * 9) + 1;
        }
        if (d.truncated()) {
            texts.add(new Text(0, y, Component.translatable("foundry_apparatus.viewer.interaction.more").getVisualOrderText(), MUTED));
            y += ViewerExtras.LINE;
        }
        if (!viewer.items().isEmpty()) {
            y += 2;
            for (int i = 0; i < viewer.items().size(); i++) {
                Item item = BuiltInRegistries.ITEM.get(rl(viewer.items().get(i)));
                if (item != Items.AIR) {
                    slots.add(new Slot((i % 9) * ROW, y + (i / 9) * ROW, List.of(new ItemStack(item)), Role.INPUT));
                }
            }
            y += ((viewer.items().size() + 8) / 9) * ROW;
        }
        slots.removeIf(slot -> slot.stacks().stream().allMatch(ItemStack::isEmpty));
        return new Layout(List.copyOf(slots), List.copyOf(texts), List.copyOf(machineIcons), Math.max(ROW + 2, y));
    }

    /** A translation key when the language has it, otherwise the text as written. */
    static Component text(String keyOrText) {
        return Component.translatableWithFallback(keyOrText, keyOrText);
    }

    private static ResourceLocation rl(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    private static Optional<String> string(JsonObject params, String name) {
        return params.get(name).filter(v -> v instanceof JsonValue.JsonString).map(v -> ((JsonValue.JsonString) v).value());
    }

    private static Optional<Double> number(JsonObject params, String name) {
        return params.get(name).filter(v -> v instanceof JsonValue.JsonNumber).map(v -> ((JsonValue.JsonNumber) v).value().doubleValue());
    }

    private static Optional<Boolean> bool(JsonObject params, String name) {
        return params.get(name).filter(v -> v instanceof JsonValue.JsonBoolean).map(v -> ((JsonValue.JsonBoolean) v).value());
    }

    /** An item or block id, or a {@code #tag} (every item of the tag, for the slot to cycle through). */
    static List<ItemStack> stacksOf(String idOrTag) {
        List<ItemStack> out = new ArrayList<>();
        if (idOrTag.startsWith("#")) {
            ResourceLocation tag = ResourceLocation.tryParse(idOrTag.substring(1));
            if (tag != null) {
                BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM, tag)).ifPresent(set -> set.forEach(h -> {
                    if (out.size() < 32) {
                        out.add(new ItemStack(h.value()));
                    }
                }));
                if (out.isEmpty()) {
                    BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, tag)).ifPresent(set -> set.forEach(h -> {
                        if (out.size() < 32 && h.value().asItem() != Items.AIR) {
                            out.add(new ItemStack(h.value().asItem()));
                        }
                    }));
                }
            }
            return out;
        }
        ResourceLocation id = ResourceLocation.tryParse(idOrTag);
        if (id != null) {
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item == Items.AIR) {
                item = BuiltInRegistries.BLOCK.get(id).asItem();
            }
            if (item != Items.AIR) {
                out.add(new ItemStack(item));
            }
        }
        return out;
    }

    /** A parameter naming an item or block: a string, or an object with {@code item}, {@code block} or {@code id}. */
    private static List<ItemStack> stacksIn(JsonObject params, String name) {
        Optional<JsonValue> v = params.get(name);
        if (v.isEmpty()) {
            return List.of();
        }
        if (v.get() instanceof JsonValue.JsonString s) {
            return stacksOf(s.value());
        }
        if (v.get() instanceof JsonObject o) {
            for (String key : List.of("item", "block", "id")) {
                Optional<String> id = string(o, key);
                if (id.isPresent()) {
                    int count = number(o, "count").map(Double::intValue).orElse(1);
                    return stacksOf(id.get()).stream().map(st -> st.copyWithCount(Math.max(1, Math.min(count, st.getMaxStackSize())))).toList();
                }
            }
        }
        return List.of();
    }

    private static List<ItemStack> triggerStacks(WorldInteractionDescriptor d) {
        for (String key : List.of("item", "block")) {
            List<ItemStack> stacks = stacksIn(d.triggerParams(), key);
            if (!stacks.isEmpty()) {
                return stacks;
            }
        }
        return List.of();
    }

    private static Component triggerSentence(WorldInteractionDescriptor d, boolean withItem) {
        String trigger = d.trigger().path();
        JsonObject p = d.triggerParams();
        String key = "foundry_apparatus.viewer.interaction.do." + trigger;
        return switch (trigger) {
            case "player_interact" -> Component.translatable(key + (bool(p, "sneaking").orElse(false) ? ".sneaking" : "")
                    + (withItem ? ".item" : ""));
            case "item_thrown_in_area", "falling_block_landed" -> Component.translatable(key + (withItem ? ".item" : ""));
            case "explosion_nearby", "lightning_struck" -> Component.translatable(key, number(p, "radius").map(Double::intValue).orElse(1));
            default -> Component.translatableWithFallback(LogicLabels.key(LogicLabels.Kind.TRIGGER, d.trigger()), d.trigger().toString());
        };
    }

    private static String clock(int ticks) {
        int minutes = (int) (((ticks % 24000) + 24000) % 24000 / 1000.0 * 60) + 6 * 60;
        return String.format(Locale.ROOT, "%02d:%02d", (minutes / 60) % 24, minutes % 60);
    }

    private static Component named(String registry, String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id.startsWith("#") ? id.substring(1) : id);
        if (rl == null) {
            return Component.literal(id);
        }
        String key = registry + "." + rl.getNamespace() + "." + rl.getPath().replace('/', '.');
        return Component.translatableWithFallback(key, humanize(rl.getPath()));
    }

    private static String humanize(String path) {
        String last = path.substring(path.lastIndexOf('/') + 1).replace('_', ' ');
        return last.isEmpty() ? last : Character.toUpperCase(last.charAt(0)) + last.substring(1);
    }

    private static Component condition(ConditionSummary c) {
        JsonObject p = c.params();
        String base = "foundry_apparatus.viewer.interaction.if." + c.type().path();
        return switch (c.type().path()) {
            case "weather" -> Component.translatable(base + "." + string(p, "is").orElse("clear"));
            case "time_of_day" -> Component.translatable(base, clock(number(p, "min").orElse(0.0).intValue()),
                    clock(number(p, "max").orElse(0.0).intValue()));
            case "dimension" -> Component.translatable(base, named("dimension", string(p, "dimension").orElse("")));
            case "biome" -> Component.translatable(base, named("biome", string(p, "biome").orElse("")));
            case "block_at" -> {
                List<ItemStack> block = stacksIn(p, "block");
                yield Component.translatable(base, block.isEmpty() ? Component.literal(string(p, "block").orElse("?")) : block.get(0).getHoverName());
            }
            case "formed" -> Component.translatable(base + "." + bool(p, "is").orElse(true));
            case "machine_state" -> Component.translatable(base, Component.translatable("gui.foundry_apparatus.state." + string(p, "is").orElse("idle")));
            case "redstone_level", "entity_count" -> Component.translatable(base, string(p, "op").orElse(">="),
                    number(p, "value").map(v -> String.valueOf(v.intValue())).orElse("?"),
                    string(p, "entity").map(e -> named("entity", e)).orElse(Component.translatable("foundry_apparatus.viewer.interaction.creatures")));
            default -> Component.translatableWithFallback(LogicLabels.key(LogicLabels.Kind.CONDITION, c.type()), c.type().toString());
        };
    }

    /** The real items a result shows: from → to for a transformation, the block placed, the item dropped, an egg. */
    private static List<List<ItemStack>> icons(ActionSummary a) {
        JsonObject p = a.params();
        List<List<ItemStack>> out = new ArrayList<>();
        switch (a.type().path()) {
            case "transform_block" -> {
                List<ItemStack> from = stacksIn(p, "from");
                List<ItemStack> to = stacksIn(p, "to");
                if (!from.isEmpty()) {
                    out.add(from);
                }
                if (!to.isEmpty()) {
                    out.add(to);
                }
            }
            case "place_block" -> {
                List<ItemStack> block = stacksIn(p, "block");
                if (!block.isEmpty()) {
                    out.add(block);
                }
            }
            case "drop_item" -> {
                List<ItemStack> item = stacksIn(p, "item");
                if (!item.isEmpty()) {
                    out.add(item);
                }
            }
            case "spawn_entity" -> string(p, "entity").flatMap(e -> Optional.ofNullable(ResourceLocation.tryParse(e)))
                    .flatMap(rl -> BuiltInRegistries.ENTITY_TYPE.getOptional(rl))
                    .map(SpawnEggItem::byId).ifPresent(egg -> out.add(List.of(new ItemStack(egg))));
            default -> {
            }
        }
        return out;
    }

    private static Component result(ActionSummary a, WorldInteractionDescriptor d) {
        JsonObject p = a.params();
        String base = "foundry_apparatus.viewer.interaction.then." + a.type().path();
        Component main = switch (a.type().path()) {
            case "transform_block" -> Component.translatable(base);
            case "place_block" -> Component.translatable(base);
            case "break_block" -> Component.translatable(base + (bool(p, "drop").orElse(true) ? "" : ".no_drop"));
            case "drop_item" -> Component.translatable(base);
            case "spawn_entity" -> Component.translatable(base, string(p, "entity").map(e -> named("entity", e)).orElse(Component.literal("?")),
                    number(p, "count").map(Double::intValue).orElse(1));
            case "damage_entities" -> Component.translatable(base, number(p, "amount").map(v -> String.valueOf(v.intValue())).orElse("?"));
            case "apply_effect" -> Component.translatable(base, string(p, "effect").map(e -> named("effect", e)).orElse(Component.literal("?")),
                    number(p, "duration_ticks").map(t -> String.valueOf(Math.round(t / 20))).orElse("?"));
            case "controlled_explosion" -> Component.translatable(base);
            default -> Component.translatableWithFallback(LogicLabels.key(LogicLabels.Kind.ACTION, a.type()), a.type().toString());
        };
        var out = main.copy();
        if (d.chance() < 100) {
            out.append(Component.translatable("foundry_apparatus.viewer.interaction.chance", trim(d.chance())).withStyle(ChatFormatting.DARK_GRAY));
        }
        if (a.delayTicks() > 0) {
            out.append(Component.translatable("foundry_apparatus.viewer.interaction.after", trim(a.delayTicks() / 20.0)).withStyle(ChatFormatting.DARK_GRAY));
        }
        return out;
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }
}
