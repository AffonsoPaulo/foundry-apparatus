package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.json.JsoncParser;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * What the validator needs to know about one file under {@code assets/}, computed once when the file is read (and
 * cached with it): the parsed document of JSON files, the header of PNG images, the signature of Ogg sounds. Pure Java,
 * no image or audio library, so other validators (TypeScript, browser) can apply the same rules.
 */
public sealed interface AssetContent {

    /** A {@code .json} or {@code .mcmeta} file. */
    record Json(JsoncParser.ParseResult parsed) implements AssetContent {
    }

    /**
     * A {@code .png} file; {@code problem} is empty for a structurally valid PNG. {@code fatal} problems make the game
     * refuse the image; a non-fatal one (a wrong chunk checksum, which the game's decoder ignores) only means damage.
     */
    record Image(Optional<String> problem, boolean fatal, int width, int height) implements AssetContent {

        static Image fatal(String problem, int width, int height) {
            return new Image(Optional.of(problem), true, width, height);
        }
    }

    /** An {@code .ogg} file; {@code problem} is empty for an Ogg Vorbis stream. */
    record Sound(Optional<String> problem) implements AssetContent {
    }

    /** Any other file (the game ignores it or reads it with its own rules). */
    record Other() implements AssetContent {
    }

    static AssetContent inspect(String path, byte[] bytes, int maxDepth) {
        if (path.endsWith(".json") || path.endsWith(".mcmeta")) {
            return new Json(JsoncParser.parse(path, bytes, maxDepth));
        }
        if (path.endsWith(".png")) {
            return png(bytes);
        }
        if (path.endsWith(".ogg")) {
            return ogg(bytes);
        }
        return new Other();
    }

    /** Walks the PNG chunks like the game decoder: signature, IHDR first, at least one IDAT, IEND last; checksums only flag damage. */
    static Image png(byte[] bytes) {
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
        if (bytes.length < 8 + 25) {
            return Image.fatal("the file is too short to be a PNG image", 0, 0);
        }
        for (int i = 0; i < 8; i++) {
            if (bytes[i] != signature[i]) {
                return Image.fatal("the file does not start with the PNG signature", 0, 0);
            }
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        int offset = 8;
        int width = 0;
        int height = 0;
        boolean idat = false;
        boolean first = true;
        String damaged = null;
        while (offset + 12 <= bytes.length) {
            long length = Integer.toUnsignedLong(buffer.getInt(offset));
            if (offset + 12 + length > bytes.length) {
                return Image.fatal("a chunk extends beyond the end of the file (truncated image)", width, height);
            }
            String type = new String(bytes, offset + 4, 4, StandardCharsets.ISO_8859_1);
            CRC32 crc = new CRC32();
            crc.update(bytes, offset + 4, 4 + (int) length);
            if ((int) crc.getValue() != buffer.getInt(offset + 8 + (int) length)) {
                damaged = "chunk " + type + " has a wrong checksum (the file was damaged)";
            }
            if (first) {
                if (!type.equals("IHDR") || length != 13) {
                    return Image.fatal("the first chunk is not a valid IHDR header", 0, 0);
                }
                width = buffer.getInt(offset + 8);
                height = buffer.getInt(offset + 12);
                int depth = bytes[offset + 16] & 0xff;
                int color = bytes[offset + 17] & 0xff;
                if (width <= 0 || height <= 0) {
                    return Image.fatal("the image has no pixels (" + width + "x" + height + ")", 0, 0);
                }
                if (!validDepth(color, depth)) {
                    return Image.fatal("unsupported colour type " + color + " with bit depth " + depth, width, height);
                }
                first = false;
            } else if (type.equals("IDAT")) {
                idat = true;
            } else if (type.equals("IEND")) {
                if (!idat) {
                    return Image.fatal("the image has no pixel data (IDAT)", width, height);
                }
                return new Image(Optional.ofNullable(damaged), false, width, height); // the game ignores checksums
            }
            offset += 12 + (int) length;
        }
        return Image.fatal("the image ends without an IEND chunk (truncated image)", width, height);
    }

    private static boolean validDepth(int color, int depth) {
        return switch (color) {
            case 0 -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16;
            case 3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8;
            case 2, 4, 6 -> depth == 8 || depth == 16;
            default -> false;
        };
    }

    /** First Ogg page with a Vorbis identification header. */
    static Sound ogg(byte[] bytes) {
        if (bytes.length < 35 || bytes[0] != 'O' || bytes[1] != 'g' || bytes[2] != 'g' || bytes[3] != 'S') {
            return new Sound(Optional.of("the file is not an Ogg stream (missing 'OggS' signature)"));
        }
        int segments = bytes[26] & 0xff;
        int packet = 27 + segments;
        if (bytes.length < packet + 7 || bytes[packet] != 1
                || !new String(bytes, packet + 1, 6, StandardCharsets.ISO_8859_1).equals("vorbis")) {
            return new Sound(Optional.of("the Ogg stream is not Vorbis audio (Minecraft only plays Ogg Vorbis)"));
        }
        return new Sound(Optional.empty());
    }
}
