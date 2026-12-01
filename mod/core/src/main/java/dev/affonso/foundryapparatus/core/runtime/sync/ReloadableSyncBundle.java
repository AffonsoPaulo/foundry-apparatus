package dev.affonso.foundryapparatus.core.runtime.sync;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Reloadable content sent to clients after a reload ({@code foundry_apparatus:reloadable_sync}): strict JSON sections
 * keyed by name (GUIs, logic metadata, structure patterns, reloadable machine sections), deflate-compressed and split
 * into chunks of at most {@link #MAX_CHUNK_BYTES}. The client assembles a generation atomically.
 */
public final class ReloadableSyncBundle {

    public static final int MAX_CHUNK_BYTES = 512 * 1024;

    private final long generation;
    private final SortedMap<String, String> sections;

    public ReloadableSyncBundle(long generation, Map<String, String> sections) {
        this.generation = generation;
        this.sections = Collections.unmodifiableSortedMap(new TreeMap<>(sections));
    }

    public long generation() {
        return generation;
    }

    public SortedMap<String, String> sections() {
        return sections;
    }

    /** One chunk: index, total and compressed bytes. */
    public record Chunk(long generation, int index, int total, byte[] data) {
    }

    public List<Chunk> toChunks() {
        byte[] compressed = deflate(serialize());
        int total = Math.max(1, (compressed.length + MAX_CHUNK_BYTES - 1) / MAX_CHUNK_BYTES);
        List<Chunk> chunks = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            int from = i * MAX_CHUNK_BYTES;
            int to = Math.min(compressed.length, from + MAX_CHUNK_BYTES);
            chunks.add(new Chunk(generation, i, total, java.util.Arrays.copyOfRange(compressed, from, to)));
        }
        return chunks;
    }

    /**
     * Assembles chunks of one generation (any order). Throws {@link IllegalArgumentException} when chunks are missing,
     * duplicated or mixed across generations.
     */
    public static ReloadableSyncBundle assemble(List<Chunk> chunks) {
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("no chunks");
        }
        long generation = chunks.get(0).generation();
        int total = chunks.get(0).total();
        byte[][] parts = new byte[total][];
        for (Chunk c : chunks) {
            if (c.generation() != generation || c.total() != total || c.index() < 0 || c.index() >= total || parts[c.index()] != null) {
                throw new IllegalArgumentException("inconsistent chunk " + c.index() + "/" + c.total() + " of generation " + c.generation());
            }
            parts[c.index()] = c.data();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            if (part == null) {
                throw new IllegalArgumentException("missing chunk");
            }
            out.writeBytes(part);
        }
        return deserialize(generation, inflate(out.toByteArray()));
    }

    private byte[] serialize() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeInt(out, sections.size());
        for (Map.Entry<String, String> e : sections.entrySet()) {
            writeBytes(out, e.getKey().getBytes(StandardCharsets.UTF_8));
            writeBytes(out, e.getValue().getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private static ReloadableSyncBundle deserialize(long generation, byte[] data) {
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(data);
        int count = buffer.getInt();
        Map<String, String> sections = new TreeMap<>();
        for (int i = 0; i < count; i++) {
            String key = readString(buffer);
            sections.put(key, readString(buffer));
        }
        return new ReloadableSyncBundle(generation, sections);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.writeBytes(java.nio.ByteBuffer.allocate(4).putInt(value).array());
    }

    private static void writeBytes(ByteArrayOutputStream out, byte[] bytes) {
        writeInt(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static String readString(java.nio.ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.getInt()];
        buffer.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        deflater.setInput(data);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (!deflater.finished()) {
            out.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.end();
        return out.toByteArray();
    }

    /** Limit on the inflated size, to protect clients from decompression bombs. */
    static final int MAX_INFLATED_BYTES = 64 * 1024 * 1024;

    private static byte[] inflate(byte[] data) {
        Inflater inflater = new Inflater();
        inflater.setInput(data);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try {
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IllegalArgumentException("truncated bundle");
                }
                out.write(buffer, 0, n);
                if (out.size() > MAX_INFLATED_BYTES) {
                    throw new IllegalArgumentException("bundle too large");
                }
            }
        } catch (DataFormatException e) {
            throw new IllegalArgumentException("corrupt bundle", e);
        } finally {
            inflater.end();
        }
        return out.toByteArray();
    }
}
