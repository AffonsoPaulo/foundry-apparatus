package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import dev.affonso.foundryapparatus.api.v1.ResourceCodec;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.integration.ExtensionDispatch;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * A machine storage of an addon resource type (spec 004 T005c). It wraps the addon's {@link ExtensionStorage} and saves
 * through the addon's {@link ResourceCodec}. Every call into addon code is wrapped: a failure is reported as
 * {@code FA-API-009} and reads as "nothing happened" (0 moved, empty), so a broken addon never corrupts a machine.
 *
 * <p>Saved payload: {@code addon_type} (the resource type, so the contents stay identifiable after the storage leaves the
 * definition), {@code codec_version} and {@code contents} (what the codec wrote).
 */
public final class ExtensionResourceStorage extends ResourceStorage {

    public static final String TYPE_KEY = "addon_type";
    public static final String VERSION_KEY = "codec_version";
    public static final String CONTENTS_KEY = "contents";

    private final String owner;
    private final ExtensionStorage delegate;
    private final ResourceCodec codec;
    /** Last payload written successfully: kept when the codec fails while saving, so a save never loses contents. */
    private Map<String, Object> lastPayload;

    public ExtensionResourceStorage(String storageId, Identifier resourceTypeId, StorageSlotSpec.Direction direction, String owner,
            ExtensionStorage delegate, ResourceCodec codec) {
        super(storageId, resourceTypeId, direction);
        this.owner = Objects.requireNonNull(owner, "owner");
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    /** The mod that registered this storage's type. */
    public String owner() {
        return owner;
    }

    private <T> T guarded(String step, Supplier<T> call, T fallback) {
        try {
            return call.get();
        } catch (Exception | LinkageError e) {
            ExtensionDispatch.defaultFaultSink().accept(new ExtensionDispatch.Fault(owner, resourceTypeId(),
                    step + " of storage '" + storageId() + "': " + e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ": " + e.getMessage())));
            return fallback;
        }
    }

    public long amount() {
        return Math.max(0, guarded("amount", delegate::amount, 0L));
    }

    public long capacity() {
        return Math.max(0, guarded("capacity", delegate::capacity, 0L));
    }

    public Optional<Identifier> substance() {
        Optional<Identifier> s = guarded("substance", delegate::substance, Optional.empty());
        return s == null ? Optional.empty() : s;
    }

    /** Adds up to {@code amount} of {@code substance}; returns how much was (or would be) added, never more than asked. */
    public long insert(Optional<Identifier> substance, long amount, boolean simulate) {
        requirePositive(amount);
        if (amount == 0) {
            return 0;
        }
        long done = Math.min(amount, Math.max(0, guarded("insert", () -> delegate.insert(substance, amount, simulate), 0L)));
        if (!simulate && done > 0) {
            mutated();
        }
        return done;
    }

    /** Removes up to {@code amount}; returns how much was (or would be) removed, never more than asked. */
    public long extract(long amount, boolean simulate) {
        requirePositive(amount);
        if (amount == 0) {
            return 0;
        }
        long done = Math.min(amount, Math.max(0, guarded("extract", () -> delegate.extract(amount, simulate), 0L)));
        if (!simulate && done > 0) {
            mutated();
        }
        return done;
    }

    @Override
    public boolean isEmpty() {
        return amount() == 0;
    }

    @Override
    public Map<String, Object> toPayload() {
        long held = guarded("amount", delegate::amount, -1L);
        if (held < 0) {
            return lastPayload; // the addon failed: keep what was saved last rather than nothing
        }
        if (held == 0) {
            lastPayload = null;
            return null;
        }
        Map<String, Object> contents = guarded("encode", () -> codec.encode(delegate), null);
        Optional<String> bad = contents == null ? Optional.empty() : unsupported(contents);
        if (bad.isPresent()) {
            ExtensionDispatch.defaultFaultSink().accept(new ExtensionDispatch.Fault(owner, resourceTypeId(),
                    "encode of storage '" + storageId() + "': " + bad.get()));
        }
        if (contents == null || bad.isPresent()) {
            return lastPayload; // the codec failed: keep what was saved last rather than nothing
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(TYPE_KEY, resourceTypeId().toString());
        payload.put(VERSION_KEY, guarded("codec version", codec::version, 0));
        payload.put(CONTENTS_KEY, new LinkedHashMap<>(contents));
        lastPayload = payload;
        return payload;
    }

    /**
     * Replaces the contents with a saved payload.
     *
     * @return {@code false} when the codec can't read it: the storage is then left empty and the caller keeps the payload
     *         untouched in {@code preserved_storages}
     */
    public boolean read(Map<String, Object> payload) {
        if (!clear()) {
            return false; // the addon kept some contents: decoding on top would duplicate them
        }
        if (payload == null || payload.isEmpty()) {
            return true;
        }
        if (!(payload.get(CONTENTS_KEY) instanceof Map<?, ?> raw) || !(payload.get(VERSION_KEY) instanceof Number version)) {
            return false;
        }
        Map<String, Object> contents = new LinkedHashMap<>();
        raw.forEach((k, v) -> contents.put(String.valueOf(k), v));
        boolean ok = Boolean.TRUE.equals(guarded("decode", () -> codec.decode(delegate, contents, version.intValue()), false));
        if (!ok) {
            clear(); // a half-read storage would mix old and new contents
            return false;
        }
        lastPayload = new LinkedHashMap<>(payload);
        return true; // like native storages, loading does not notify the listener
    }

    /** Transactions restore their own snapshots through here; an unreadable snapshot leaves the storage empty. */
    @Override
    public Map<String, Object> loadPayload(Map<String, Object> payload) {
        read(payload);
        return null;
    }

    /** Empties the storage; {@code false} (and a fault) when the addon kept something. */
    private boolean clear() {
        long held = amount();
        if (held > 0) {
            guarded("extract", () -> delegate.extract(held, false), 0L);
        }
        if (amount() > 0) {
            ExtensionDispatch.defaultFaultSink().accept(new ExtensionDispatch.Fault(owner, resourceTypeId(),
                    "storage '" + storageId() + "' could not be emptied before loading; its saved contents were kept aside"));
            return false;
        }
        return true;
    }

    /** What the save can't hold, or empty: values must be text, booleans, numbers, maps and same-kind lists. */
    static Optional<String> unsupported(Object value) {
        return switch (value) {
            case null -> Optional.of("a null value");
            case String s -> Optional.empty();
            case Boolean b -> Optional.empty();
            case Integer i -> Optional.empty();
            case Long l -> Optional.empty();
            case Double d -> Optional.empty();
            case Float f -> Optional.empty();
            case Short s -> Optional.empty();
            case Byte b -> Optional.empty();
            case Map<?, ?> map -> map.entrySet().stream().map(e -> e.getKey() == null ? Optional.of("a null key")
                    : unsupported(e.getValue())).flatMap(Optional::stream).findFirst();
            case java.util.List<?> list -> {
                Optional<String> inner = list.stream().map(ExtensionResourceStorage::unsupported).flatMap(Optional::stream).findFirst();
                if (inner.isPresent()) {
                    yield inner;
                }
                long kinds = list.stream().map(Object::getClass).map(c -> Map.class.isAssignableFrom(c) ? Map.class
                        : java.util.List.class.isAssignableFrom(c) ? java.util.List.class : c).distinct().count();
                yield kinds > 1 ? Optional.of("a list mixing kinds of values") : Optional.empty();
            }
            default -> Optional.of("a value of type " + value.getClass().getName());
        };
    }
}
