package dev.affonso.foundryapparatus.core.loader;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * One datapack contribution to the reloadable layer. Only {@code data/<namespace>/foundry_apparatus/guis/} and
 * {@code .../logic/} are accepted as overrides; anything else under {@code data/<namespace>/foundry_apparatus/} is
 * reported with {@code FA-COMPAT-005} and ignored.
 *
 * @param packId pack name; diagnostics use {@code <packId>/<relativePath>} as file
 * @param packOrder game pack order; a higher order wins
 * @param entries files relative to the datapack root, e.g. {@code data/mypack/foundry_apparatus/guis/main.json}
 */
public record VirtualOverlaySource(String packId, int packOrder, List<OverlayEntry> entries) {

    /** One file of the overlay. */
    public record OverlayEntry(String relativePath, byte[] content) {
        public OverlayEntry {
            Objects.requireNonNull(relativePath, "relativePath");
            relativePath = relativePath.replace('\\', '/');
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof OverlayEntry e && e.relativePath.equals(relativePath) && Arrays.equals(e.content, content);
        }

        @Override
        public int hashCode() {
            return relativePath.hashCode() * 31 + Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "OverlayEntry[" + relativePath + ", " + content.length + " bytes]";
        }
    }

    public VirtualOverlaySource {
        Objects.requireNonNull(packId, "packId");
        entries = List.copyOf(entries);
    }
}
