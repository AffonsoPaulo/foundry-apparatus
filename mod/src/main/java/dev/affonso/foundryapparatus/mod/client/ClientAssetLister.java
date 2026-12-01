package dev.affonso.foundryapparatus.mod.client;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lists the client's resources (vanilla, mods, resource packs and the pack folder's own) for the catalog. Runs the
 * listing on the client thread, where the resource manager lives. Client-only: installed by the client entrypoint.
 */
public final class ClientAssetLister {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    private ClientAssetLister() {
    }

    public static Optional<PackCatalog.Assets> list() {
        Minecraft client = Minecraft.getInstance();
        try {
            return Optional.of(client.isSameThread() ? read(client.getResourceManager())
                    : client.submit(() -> read(client.getResourceManager())).get(30, TimeUnit.SECONDS));
        } catch (Exception e) {
            LOGGER.warn("Foundry Apparatus could not list the client assets for the catalog: {}", e.toString());
            return Optional.empty();
        }
    }

    private static PackCatalog.Assets read(ResourceManager resources) {
        return new PackCatalog.Assets(ids(resources, "models", ".json"), ids(resources, "textures", ".png"),
                ids(resources, "blockstates", ".json"), ids(resources, "sounds", ".ogg"));
    }

    private static SortedSet<Identifier> ids(ResourceManager resources, String folder, String extension) {
        SortedSet<Identifier> ids = new TreeSet<>();
        for (ResourceLocation location : resources.listResources(folder, l -> l.getPath().endsWith(extension)).keySet()) {
            String path = location.getPath();
            Identifier.tryParse(location.getNamespace() + ":" + path.substring(folder.length() + 1, path.length() - extension.length()))
                    .ifPresent(ids::add);
        }
        return ids;
    }
}
