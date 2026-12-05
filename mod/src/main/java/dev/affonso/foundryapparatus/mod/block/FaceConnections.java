package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.mc.ExternalConnectorBridge;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.storage.ExtensionResourceStorage;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * The storages of one addon resource type that a face reaches, as connector connections (spec 004 §3.3). Each connection
 * already applies the face's rules: the side mode and storage direction ({@link FaceAccess.Entry#insert()},
 * {@link FaceAccess.Entry#extract()}) and the per-tick automation budget, so a bridge only translates calls.
 */
public final class FaceConnections {

    private FaceConnections() {
    }

    /** The connections of {@code type} on this face, in definition order; empty when the face reaches none. */
    public static List<ExternalConnectorBridge.Connection> of(FaceAccess access, Identifier type, Optional<Direction> side) {
        List<ExternalConnectorBridge.Connection> out = new ArrayList<>();
        for (FaceAccess.Entry entry : access.of(ExtensionResourceStorage.class)) {
            if (entry.storage().resourceTypeId().equals(type) && (entry.insert() || entry.extract())) {
                out.add(new FaceConnection(entry, side));
            }
        }
        return out;
    }

    private record FaceConnection(FaceAccess.Entry entry, Optional<Direction> face)
            implements ExternalConnectorBridge.Connection {

        @Override
        public ExtensionStorage storage() {
            ExtensionResourceStorage storage = (ExtensionResourceStorage) entry.storage();
            return new ExtensionStorage() {
                @Override
                public long amount() {
                    return storage.amount();
                }

                @Override
                public long capacity() {
                    return storage.capacity();
                }

                @Override
                public Optional<Identifier> substance() {
                    return storage.substance();
                }

                @Override
                public long insert(Optional<Identifier> substance, long amount, boolean simulate) {
                    if (!entry.insert() || amount <= 0) {
                        return 0;
                    }
                    long moved = storage.insert(substance, entry.limit().allowIn(amount), simulate);
                    if (!simulate) {
                        entry.limit().spentIn(moved);
                    }
                    return moved;
                }

                @Override
                public long extract(long amount, boolean simulate) {
                    if (!entry.extract() || amount <= 0) {
                        return 0;
                    }
                    long moved = storage.extract(entry.limit().allowOut(amount), simulate);
                    if (!simulate) {
                        entry.limit().spentOut(moved);
                    }
                    return moved;
                }
            };
        }

        @Override
        public Optional<Direction> side() {
            return face;
        }

        @Override
        public boolean canInsert() {
            return entry.insert();
        }

        @Override
        public boolean canExtract() {
            return entry.extract();
        }
    }
}
