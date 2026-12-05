package dev.affonso.foundryapparatus.core.validation;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryItemDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SingleBlockCarrier;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.model.VisualDefinition;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * SHA-256 digest of the startup-scoped fields of a definition, computed from the normalized model (never from
 * the source text), so formatting, key order, comments and explicit defaults do not change it.
 */
public final class StartupDigest {

    private StartupDigest() {
    }

    /** Digest of a machine's startup fields (multiblock pattern/key, GUI, logic and upgrades excluded). */
    public static String machine(Identifier id, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, dev.affonso.foundryapparatus.core.model.BreakRules onBreak, VisualDefinition visual) {
        return machine(id, previousIds, displayName, carrier, storages, onBreak, visual,
                dev.affonso.foundryapparatus.core.model.ItemPresentation.DEFAULT);
    }

    /** As above, with how the machine's item looks (its rarity is registry content; description and colour go with it). */
    public static String machine(Identifier id, List<Identifier> previousIds, String displayName, CarrierDefinition carrier,
            List<StorageSlotSpec> storages, dev.affonso.foundryapparatus.core.model.BreakRules onBreak, VisualDefinition visual,
            dev.affonso.foundryapparatus.core.model.ItemPresentation presentation) {
        StringBuilder sb = new StringBuilder("machine\n");
        common(sb, id, previousIds, displayName);
        sb.append("presentation|").append(presentation.digest()).append('\n');
        switch (carrier) {
            case SingleBlockCarrier s -> sb.append("single_block|").append(s.properties()).append('|')
                    .append(s.rotation()).append('|').append(s.defaultSides()).append('|').append(s.allowPlayerSideConfig()).append('|')
                    .append(s.placementFacing());
            case MultiblockCarrier m -> sb.append("multiblock|").append(m.mode()).append('|').append(m.controllerProperties())
                    .append('|').append(m.allowedRotations()).append('|').append(m.allowMirror()).append('|')
                    .append(m.assemblyTool()).append('|').append(m.wallSharing()).append('|').append(m.allowPlayerSideConfig()).append('|')
                    .append(m.placementFacing());
            case ItemCarrier i -> sb.append("item|").append(i.operationModes()).append('|').append(i.maxStackSize())
                    .append('|').append(i.barBinding()).append('|').append(i.openScreen()).append('|').append(i.maxStateBytes());
        }
        sb.append('\n');
        for (StorageSlotSpec s : storages) {
            sb.append("storage|").append(s.id()).append('|').append(s.resourceType()).append('|').append(s.capacity()).append('|').append(s.slots()).append('|').append(s.slotLimit().isPresent() ? s.slotLimit().getAsLong() : -1).append('|').append(s.acceptAnyItem())
                    .append('|').append(s.direction());
            s.filter().forEach(f -> sb.append('|').append(f.tag() ? "#" : "").append(f.id()));
            var a = s.automation(); // pipes and the side configuration on the client must agree with the server
            sb.append("|automation|").append(a.exposed()).append('|').append(a.manual()).append('|')
                    .append(a.maxInputPerTick().isPresent() ? a.maxInputPerTick().getAsLong() : -1).append('|')
                    .append(a.maxOutputPerTick().isPresent() ? a.maxOutputPerTick().getAsLong() : -1).append('|')
                    .append(a.defaultSides()).append('|').append(a.sideModes()).append('|').append(a.autoEject()).append('|')
                    .append(a.autoPull()).append('|').append(a.autoInterval());
            sb.append("|experience|").append(s.experience().orElse(""));
            var x = s.xpFluid(); // pipes on the client must see the same experience fluid as on the server
            sb.append("|xpfluid|").append(x.exposed()).append('|').append(x.output().map(Object::toString).orElse("")).append('|')
                    .append(x.millibucketsPerPoint());
            x.accept().forEach(f -> sb.append('|').append(f.tag() ? "#" : "").append(f.id()));
            new java.util.TreeMap<>(x.rates().entrySet().stream().collect(java.util.stream.Collectors.toMap(e -> e.getKey().toString(),
                    java.util.Map.Entry::getValue))).forEach((k, v) -> sb.append("|rate|").append(k).append('=').append(v));
            sb.append('\n');
        }
        sb.append("on_break|").append(onBreak.digest()).append('\n');
        assets(sb, visual);
        return sha256(sb.toString());
    }

    public static String block(AuxiliaryBlockDefinition b) {
        StringBuilder sb = new StringBuilder("block\n");
        common(sb, b.header().id(), b.previousIds(), b.displayName());
        sb.append("presentation|").append(b.presentation().digest()).append('\n');
        sb.append(b.kind()).append('|').append(b.properties()).append('\n');
        b.hatch().ifPresent(h -> sb.append("hatch|").append(h.resourceType()).append('|').append(h.storage()).append('|')
                .append(h.direction()).append('|').append(h.maxTransferPerTick()).append('|').append(h.exclusive()).append('\n'));
        assets(sb, b.visual());
        return sha256(sb.toString());
    }

    public static String item(AuxiliaryItemDefinition i) {
        StringBuilder sb = new StringBuilder("item\n");
        common(sb, i.header().id(), i.previousIds(), i.displayName());
        sb.append("presentation|").append(i.presentation().digest()).append('\n');
        sb.append(i.kind()).append('|').append(i.maxStackSize()).append('|').append(i.maxDurability()).append('|')
                .append(i.upgrade()).append('\n');
        i.tierUpgrade().ifPresent(t -> sb.append("tier_upgrade|").append(t.appliesTo()).append('|').append(t.target()).append('|')
                .append(t.consume()).append('|').append(t.requireSneak()).append('|').append(t.ownerOnly()).append('|').append(t.sound())
                .append('\n'));
        assets(sb, i.visual());
        return sha256(sb.toString());
    }

    private static void common(StringBuilder sb, Identifier id, List<Identifier> previousIds, String displayName) {
        sb.append("id|").append(id).append('\n');
        sb.append("previous_ids|").append(previousIds.stream().map(Identifier::toString).sorted().toList()).append('\n');
        sb.append("display_name|").append(displayName).append('\n');
    }

    private static void assets(StringBuilder sb, VisualDefinition visual) {
        // The states decide the block's properties and light levels (registry content), so they are part of the digest.
        new java.util.TreeMap<>(visual.states()).forEach((name, state) -> sb.append("state|").append(name).append('|')
                .append(state.model().map(Object::toString).orElse("")).append('|')
                .append(state.texture().map(Object::toString).orElse("")).append('|')
                .append(state.lightLevel().isPresent() ? state.lightLevel().getAsInt() : -1).append('\n'));
        sb.append("texture|").append(visual.texture().map(Object::toString).orElse("")).append('\n');
        sb.append("formed_properties|").append(visual.formedProperties()).append('\n'); // decides the block's state set
        visual.assetReferences().forEach(a -> sb.append("asset|").append(a.kind()).append('|').append(a.id()).append('\n'));
    }

    static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
