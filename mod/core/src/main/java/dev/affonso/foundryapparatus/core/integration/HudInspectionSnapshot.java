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
 * @param variables at most {@link HudSnapshotBuilder#MAX_VARIABLES}, only {@code hud_visible} ones
 */
public record HudInspectionSnapshot(Identifier apparatusId, boolean formed, String state, String reasonCode, int progressTicks,
        int totalDurationTicks, List<Resource> storages, List<Variable> variables) {

    private static final int VERSION = 1;

    public HudInspectionSnapshot {
        Objects.requireNonNull(apparatusId, "apparatusId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(reasonCode, "reasonCode");
        storages = List.copyOf(storages);
        variables = List.copyOf(variables);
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
            return Optional.of(new HudInspectionSnapshot(id, formed, state, reason, progress, total, storages, variables));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
