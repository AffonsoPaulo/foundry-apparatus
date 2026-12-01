package dev.affonso.foundryapparatus.mod.pack;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import org.jetbrains.annotations.Nullable;

/**
 * A pack whose files live in memory, keyed by their path inside the pack ({@code pack.mcmeta},
 * {@code data/<ns>/recipe/<path>.json}, {@code assets/<ns>/models/...}). Files are built once per pack opening.
 */
public final class InMemoryPackResources extends AbstractPackResources {

    private final SortedMap<String, byte[]> files;

    public InMemoryPackResources(PackLocationInfo location, Map<String, byte[]> files) {
        super(location);
        this.files = Collections.unmodifiableSortedMap(new TreeMap<>(files));
    }

    /** Every file, by path (tests and diagnostics). */
    public SortedMap<String, byte[]> files() {
        return files;
    }

    @Override
    @Nullable
    public IoSupplier<InputStream> getRootResource(String... elements) {
        return supplier(String.join("/", elements));
    }

    @Override
    @Nullable
    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
        return supplier(type.getDirectory() + "/" + location.getNamespace() + "/" + location.getPath());
    }

    @Override
    public void listResources(PackType type, String namespace, String path, ResourceOutput output) {
        String prefix = type.getDirectory() + "/" + namespace + "/";
        String wanted = prefix + path + "/";
        for (Map.Entry<String, byte[]> file : files.tailMap(wanted).entrySet()) {
            if (!file.getKey().startsWith(wanted)) {
                break;
            }
            ResourceLocation location = ResourceLocation.tryBuild(namespace, file.getKey().substring(prefix.length()));
            if (location != null) {
                byte[] bytes = file.getValue();
                output.accept(location, () -> new ByteArrayInputStream(bytes));
            }
        }
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        Set<String> namespaces = new TreeSet<>();
        String prefix = type.getDirectory() + "/";
        for (String path : files.keySet()) {
            if (path.startsWith(prefix)) {
                int end = path.indexOf('/', prefix.length());
                if (end > prefix.length()) {
                    namespaces.add(path.substring(prefix.length(), end));
                }
            }
        }
        return namespaces;
    }

    @Override
    public void close() {
    }

    @Nullable
    private IoSupplier<InputStream> supplier(String path) {
        byte[] bytes = files.get(path);
        return bytes == null ? null : () -> new ByteArrayInputStream(bytes);
    }
}
