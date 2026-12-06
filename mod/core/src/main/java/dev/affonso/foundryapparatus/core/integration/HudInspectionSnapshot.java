package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What an inspection HUD (Jade) shows for one machine (spec 004 T018, data-model §4): built on the server from the live
 * machine, sent to the inspecting client as a compact byte array, and drawn there without guessing anything.
 *
 * @param formed false only for a multiblock whose structure is incomplete
 * @param state {@code IDLE | RUNNING | PAUSED | ERRORED | PROTECTED}
 * @param reasonCode the status reason ({@code NONE} when there is nothing to say)
 * @param storages at most {@link HudSnapshotBuilder#MAX_STORAGES}
 * @param variables at most {@link HudSnapshotBuilder#MAX_VARIABLES}, only {@code hud_visible} ones (or the author's list)
 * @param parts which of the state, reason and progress lines to draw, and whether the storages above replace the HUD
 *     mod's own item, fluid and energy lines (the machine's {@code inspection})
 * @param lines the author's extra lines, at most 4
 * @param sharedWith on a block several wall-sharing multiblocks own: those machines, at most
 *     {@link HudSnapshotBuilder#MAX_WALL_OWNERS}; empty otherwise
 */
public record HudInspectionSnapshot(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
        int totalDurationTicks, List<Resource> storages, List<Variable> variables, Parts parts, List<Line> lines,
        List<Identifier> sharedWith) {

    private static final int VERSION = 3;

    /** Not on a shared wall. */
    public HudInspectionSnapshot(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
            int totalDurationTicks, List<Resource> storages, List<Variable> variables, Parts parts, List<Line> lines) {
        this(apparatusId, formed, state, reasonCode, progressTicks, totalDurationTicks, storages, variables, parts, lines, List.of());
    }

    /** Without inspection rules: every part, no extra line. */
    public HudInspectionSnapshot(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
            int totalDurationTicks, List<Resource> storages, List<Variable> variables) {
        this(apparatusId, formed, state, reasonCode, progressTicks, totalDurationTicks, storages, variables, Parts.ALL, List.of());
    }

    /** The same snapshot with other parts. */
    public HudInspectionSnapshot withParts(Parts other) {
        return new HudInspectionSnapshot(apparatusId, formed, state, reasonCode, progressTicks, totalDurationTicks, storages, variables, other, lines,
                sharedWith);
    }

    /** The same snapshot on a shared wall: these machines own the block (kept to the first few). */
    public HudInspectionSnapshot withSharedWith(List<Identifier> owners) {
        return new HudInspectionSnapshot(apparatusId, formed, state, reasonCode, progressTicks, totalDurationTicks, storages, variables, parts, lines,
                owners.subList(0, Math.min(owners.size(), HudSnapshotBuilder.MAX_WALL_OWNERS)));
    }

    /** Which built-in lines show. */
    public record Parts(boolean state, boolean reason, boolean progress, boolean replaceHostStorages, boolean sharedWalls) {
        public static final Parts ALL = new Parts(true, true, true, false, true);

        /** Shared walls listed. */
        public Parts(boolean state, boolean reason, boolean progress, boolean replaceHostStorages) {
            this(state, reason, progress, replaceHostStorages, true);
        }

        int bits() {
            return (state ? 1 : 0) | (reason ? 2 : 0) | (progress ? 4 : 0) | (replaceHostStorages ? 8 : 0) | (sharedWalls ? 16 : 0);
        }

        static Parts of(int bits) {
            return new Parts((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0, (bits & 16) != 0);
        }
    }

    /** An extra line: literal text, or a translation key with already formatted arguments. */
    public record Line(boolean translate, String text, List<String> args) {
        public Line {
            Objects.requireNonNull(text, "text");
            args = List.copyOf(args);
        }
    }

    public HudInspectionSnapshot {
        Objects.requireNonNull(apparatusId, "apparatusId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(reasonCode, "reasonCode");
        storages = List.copyOf(storages);
        variables = List.copyOf(variables);
        Objects.requireNonNull(parts, "parts");
        lines = List.copyOf(lines);
        sharedWith = List.copyOf(sharedWith);
    }

    /** One storage: its type, what it holds (fluid, chemical…) when it holds one kind, and how much of how much. */
    public record Resource(String storageId, Identifier type, Optional<Identifier> substance, long amount, long capacity, String unit) {
        public Resource {
            Objects.requireNonNull(storageId, "storageId");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(substance, "substance");
            Objects.requireNonNull(unit, "unit");
        }
    }

    /** One {@code hud_visible} variable, already formatted. */
    public record Variable(String name, String value) {
        public Variable {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
        }
    }

    public byte[] encode() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            out.writeUTF(apparatusId.toString());
            out.writeBoolean(formed);
            out.writeUTF(state);
            out.writeUTF(reasonCode);
            out.writeInt(progressTicks);
            out.writeInt(totalDurationTicks);
            out.writeByte(storages.size());
            for (Resource r : storages) {
                out.writeUTF(r.storageId());
                out.writeUTF(r.type().toString());
                out.writeUTF(r.substance().map(Identifier::toString).orElse(""));
                out.writeLong(r.amount());
                out.writeLong(r.capacity());
                out.writeUTF(r.unit());
            }
            out.writeByte(variables.size());
            for (Variable v : variables) {
                out.writeUTF(v.name());
                out.writeUTF(v.value());
            }
            out.writeByte(parts.bits());
            out.writeByte(lines.size());
            for (Line l : lines) {
                out.writeBoolean(l.translate());
                out.writeUTF(l.text());
                out.writeByte(l.args().size());
                for (String a : l.args()) {
                    out.writeUTF(a);
                }
            }
            out.writeByte(sharedWith.size());
            for (Identifier owner : sharedWith) {
                out.writeUTF(owner.toString());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** Reads what {@link #encode()} wrote; empty for anything else (another version, truncated, malformed). */
    public static Optional<HudInspectionSnapshot> decode(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readByte() != VERSION) {
                return Optional.empty();
            }
            Identifier id = Identifier.parse(in.readUTF());
            boolean formed = in.readBoolean();
            String state = in.readUTF();
            String reason = in.readUTF();
            int progress = in.readInt();
            int total = in.readInt();
            int storageCount = Math.min(in.readUnsignedByte(), HudSnapshotBuilder.MAX_STORAGES);
            List<Resource> storages = new ArrayList<>();
            for (int i = 0; i < storageCount; i++) {
                String storage = in.readUTF();
                Identifier type = Identifier.parse(in.readUTF());
                String substance = in.readUTF();
                storages.add(new Resource(storage, type, substance.isEmpty() ? Optional.empty() : Optional.of(Identifier.parse(substance)),
                        in.readLong(), in.readLong(), in.readUTF()));
            }
            int variableCount = Math.min(in.readUnsignedByte(), HudSnapshotBuilder.MAX_VARIABLES);
            List<Variable> variables = new ArrayList<>();
            for (int i = 0; i < variableCount; i++) {
                variables.add(new Variable(in.readUTF(), in.readUTF()));
            }
            Parts parts = Parts.of(in.readUnsignedByte());
            int lineCount = Math.min(in.readUnsignedByte(), HudSnapshotBuilder.MAX_LINES);
            List<Line> lines = new ArrayList<>();
            for (int i = 0; i < lineCount; i++) {
                boolean translate = in.readBoolean();
                String text = in.readUTF();
                int argCount = Math.min(in.readUnsignedByte(), HudSnapshotBuilder.MAX_LINE_ARGS);
                List<String> args = new ArrayList<>();
                for (int a = 0; a < argCount; a++) {
                    args.add(in.readUTF());
                }
                lines.add(new Line(translate, text, args));
            }
            int ownerCount = Math.min(in.readUnsignedByte(), HudSnapshotBuilder.MAX_WALL_OWNERS);
            List<Identifier> owners = new ArrayList<>();
            for (int i = 0; i < ownerCount; i++) {
                owners.add(Identifier.parse(in.readUTF()));
            }
            return Optional.of(new HudInspectionSnapshot(id, formed, state, reason, progress, total, storages, variables, parts, lines, owners));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
