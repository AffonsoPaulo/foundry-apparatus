package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition;
import dev.affonso.foundryapparatus.core.model.GuiLayoutDefinition.GuiWidgetDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

/**
 * What a client needs to build and draw a machine menu: the effective GUI layout reduced to the widgets this build
 * renders, with item slots resolved to a storage and a slot index. The server builds its menu from the same value it
 * sends, so slot layouts are identical on both sides. Widgets of inactive phase-gated features (variables) and widgets
 * of later tasks (upgrade slots, side configuration panel) are left out.
 */
public record MenuLayout(int width, int height, Optional<ResourceLocation> background, List<Widget> widgets,
        boolean sideConfigEditable, List<StorageInfo> storages, Title title) {

    /** Where the title is drawn: {@code align} is left, center, right or hidden; {@code x}/{@code y} override when set. */
    public record Title(String align, Optional<Integer> x, Optional<Integer> y) {
        public static final Title CENTER = new Title("CENTER", Optional.empty(), Optional.empty());
    }

    /** A storage the side configuration can bind a face to: its id and resource kind (item, fluid, energy). */
    public record StorageInfo(String id, String kind) {
    }

    /** Hard caps that keep a layout inside the menu-opening packet (NeoForge accepts at most 32600 bytes). */
    public static final int MAX_WIDGETS = 256;
    public static final int MAX_SIZE = 4096;
    public static final int MAX_STORAGES = 64;
    private static final int MAX_STRING = 128;

    public enum Kind { ITEM_SLOT, PLAYER_INVENTORY, RESOURCE_GAUGE, PROGRESS_BAR, STATUS_INDICATOR, SIDE_CONFIG_PANEL }

    /**
     * A rendered widget; {@code storage} is empty when the widget binds nothing; for item slots, {@code slot} is the slot
     * index and {@code limit} the declared slot_limit (0 = one stack of the item).
     */
    public record Widget(Kind kind, int x, int y, int width, int height, String storage, String direction, int slot, int limit) {
    }

    public MenuLayout {
        widgets = List.copyOf(widgets);
        storages = List.copyOf(storages);
    }

    /** The layout a machine shows: its referenced GUI as currently loaded (datapack overrides included), else its inline GUI. */
    public static Optional<GuiLayoutDefinition> effective(ApparatusDefinition definition, Map<Identifier, GuiLayoutDefinition> guis) {
        if (definition.guiRef().isPresent()) {
            return Optional.ofNullable(guis.get(definition.guiRef().get()));
        }
        return definition.inlineGui();
    }

    public static MenuLayout of(GuiLayoutDefinition gui, ApparatusDefinition definition) {
        Map<String, Identifier> storageTypes = new HashMap<>();
        Map<String, StorageSlotSpec> specs = new HashMap<>();
        for (StorageSlotSpec spec : definition.storages()) {
            storageTypes.put(spec.id(), spec.resourceType());
            specs.put(spec.id(), spec);
        }
        Map<String, Integer> nextSlot = new HashMap<>();
        List<Widget> widgets = new ArrayList<>();
        boolean inventory = false;
        for (GuiWidgetDefinition w : gui.widgets()) {
            if (widgets.size() >= MAX_WIDGETS) {
                break;
            }
            if (!w.type().namespace().equals("foundry_apparatus")) {
                continue;
            }
            String binding = w.targetBinding().orElse("");
            String direction = string(w.params(), "direction").orElse("");
            Identifier type = storageTypes.get(binding);
            switch (w.type().path()) {
                case "item_slot" -> {
                    if (ResourceTypeDescriptor.ITEM.equals(type)) {
                        StorageSlotSpec spec = specs.get(binding);
                        int slot = integer(w.params(), "slot").orElseGet(() -> nextSlot.getOrDefault(binding, 0));
                        nextSlot.put(binding, Math.max(nextSlot.getOrDefault(binding, 0), slot + 1));
                        if (slot < spec.slots()) { // a missing slot is reported by the validator
                            int limit = (int) Math.min(Integer.MAX_VALUE, spec.slotLimit().orElse(0));
                            widgets.add(new Widget(Kind.ITEM_SLOT, w.x(), w.y(), w.width(), w.height(), binding, "", slot, limit));
                        }
                    }
                }
                case "player_inventory" -> {
                    if (!inventory) { // one player inventory per menu
                        inventory = true;
                        widgets.add(new Widget(Kind.PLAYER_INVENTORY, w.x(), w.y(), w.width(), w.height(), "", "", 0, 0));
                    }
                }
                case "resource_gauge" -> {
                    if (ResourceTypeDescriptor.FLUID.equals(type) || ResourceTypeDescriptor.ENERGY.equals(type)
                            || ResourceTypeDescriptor.ITEM.equals(type)) {
                        widgets.add(new Widget(Kind.RESOURCE_GAUGE, w.x(), w.y(), w.width(), w.height(), binding, direction, 0, 0));
                    }
                }
                case "progress_bar" -> widgets.add(new Widget(Kind.PROGRESS_BAR, w.x(), w.y(), w.width(), w.height(), "", direction, 0, 0));
                case "status_indicator" -> widgets.add(new Widget(Kind.STATUS_INDICATOR, w.x(), w.y(), w.width(), w.height(), "", "", 0, 0));
                case "side_config_panel" -> widgets.add(new Widget(Kind.SIDE_CONFIG_PANEL, w.x(), w.y(), w.width(), w.height(), "", "", 0, 0));
                default -> {
                    // variable widgets (phase-gated), upgrade slots and the side configuration panel are not rendered yet
                }
            }
        }
        Optional<ResourceLocation> background = gui.backgroundTexture()
                .map(id -> ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()));
        boolean editable = definition.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier single
                && single.allowPlayerSideConfig();
        List<StorageInfo> storages = new ArrayList<>();
        for (StorageSlotSpec spec : definition.storages()) {
            String kind = ResourceTypeDescriptor.ITEM.equals(spec.resourceType()) ? "item"
                    : ResourceTypeDescriptor.FLUID.equals(spec.resourceType()) ? "fluid"
                    : ResourceTypeDescriptor.ENERGY.equals(spec.resourceType()) ? "energy" : "";
            if (!kind.isEmpty() && storages.size() < MAX_STORAGES) { // what pipes and cables can reach
                storages.add(new StorageInfo(spec.id(), kind));
            }
        }
        var t = gui.title();
        Title title = new Title(t.align().name(), t.x().isPresent() ? Optional.of(t.x().getAsInt()) : Optional.empty(),
                t.y().isPresent() ? Optional.of(t.y().getAsInt()) : Optional.empty());
        return new MenuLayout(clamp(gui.width()), clamp(gui.height()), background, widgets, editable, storages, title);
    }

    private static int clamp(int value) {
        return Math.max(1, Math.min(MAX_SIZE, value));
    }

    private static Optional<String> string(JsonValue.JsonObject params, String key) {
        return params.get(key).filter(v -> v instanceof JsonValue.JsonString).map(v -> ((JsonValue.JsonString) v).value());
    }

    private static Optional<Integer> integer(JsonValue.JsonObject params, String key) {
        return params.get(key).filter(v -> v instanceof JsonValue.JsonNumber)
                .map(v -> ((JsonValue.JsonNumber) v).value().max(java.math.BigDecimal.ZERO)
                        .min(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)).intValue());
    }

    public static final StreamCodec<FriendlyByteBuf, MenuLayout> CODEC = StreamCodec.of(MenuLayout::write, MenuLayout::read);

    private static void write(FriendlyByteBuf buf, MenuLayout layout) {
        buf.writeVarInt(layout.width);
        buf.writeVarInt(layout.height);
        buf.writeOptional(layout.background, FriendlyByteBuf::writeResourceLocation);
        buf.writeVarInt(layout.widgets.size());
        for (Widget w : layout.widgets) {
            buf.writeEnum(w.kind());
            buf.writeVarInt(w.x());
            buf.writeVarInt(w.y());
            buf.writeVarInt(w.width());
            buf.writeVarInt(w.height());
            buf.writeUtf(w.storage(), MAX_STRING);
            buf.writeUtf(w.direction(), MAX_STRING);
            buf.writeVarInt(w.slot());
            buf.writeVarInt(w.limit());
        }
        buf.writeUtf(layout.title.align(), 16);
        buf.writeOptional(layout.title.x(), FriendlyByteBuf::writeVarInt);
        buf.writeOptional(layout.title.y(), FriendlyByteBuf::writeVarInt);
        buf.writeBoolean(layout.sideConfigEditable);
        buf.writeVarInt(layout.storages.size());
        for (StorageInfo s : layout.storages) {
            buf.writeUtf(s.id(), MAX_STRING);
            buf.writeUtf(s.kind(), MAX_STRING);
        }
    }

    private static MenuLayout read(FriendlyByteBuf buf) {
        int width = clamp(buf.readVarInt());
        int height = clamp(buf.readVarInt());
        Optional<ResourceLocation> background = buf.readOptional(FriendlyByteBuf::readResourceLocation);
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_WIDGETS) {
            throw new IllegalArgumentException("Too many widgets in a Foundry Apparatus menu layout: " + count);
        }
        List<Widget> widgets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            widgets.add(new Widget(buf.readEnum(Kind.class), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readUtf(MAX_STRING), buf.readUtf(MAX_STRING), buf.readVarInt(), buf.readVarInt()));
        }
        Title title = new Title(buf.readUtf(16), buf.readOptional(FriendlyByteBuf::readVarInt), buf.readOptional(FriendlyByteBuf::readVarInt));
        boolean editable = buf.readBoolean();
        int storageCount = buf.readVarInt();
        if (storageCount < 0 || storageCount > MAX_STORAGES) {
            throw new IllegalArgumentException("Too many storages in a Foundry Apparatus menu layout: " + storageCount);
        }
        List<StorageInfo> storages = new ArrayList<>(storageCount);
        for (int i = 0; i < storageCount; i++) {
            storages.add(new StorageInfo(buf.readUtf(MAX_STRING), buf.readUtf(MAX_STRING)));
        }
        return new MenuLayout(width, height, background, widgets, editable, storages, title);
    }
}
