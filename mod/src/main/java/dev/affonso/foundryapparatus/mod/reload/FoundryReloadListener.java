package dev.affonso.foundryapparatus.mod.reload;

import dev.affonso.foundryapparatus.core.loader.VirtualOverlaySource;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Part of every server data load (start and {@code /reload}): off-thread, it collects the datapacks' overrides of
 * {@code data/<ns>/foundry_apparatus/guis/} and {@code .../logic/} (one source per pack, in pack order) and prepares the
 * next snapshot. The commit happens later, once the game applied the new data (recipes, tags).
 */
public final class FoundryReloadListener extends SimplePreparableReloadListener<List<VirtualOverlaySource>> {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    @Override
    protected List<VirtualOverlaySource> prepare(ResourceManager resources, ProfilerFiller profiler) {
        Map<String, Integer> order = new HashMap<>();
        List<PackResources> packs = resources.listPacks().toList();
        for (int i = 0; i < packs.size(); i++) {
            order.put(packs.get(i).packId(), i);
        }
        Map<String, List<VirtualOverlaySource.OverlayEntry>> byPack = new TreeMap<>();
        for (Map.Entry<ResourceLocation, List<Resource>> stack
                : resources.listResourceStacks("foundry_apparatus", location -> location.getPath().endsWith(".json")).entrySet()) {
            String relative = "data/" + stack.getKey().getNamespace() + "/" + stack.getKey().getPath();
            for (Resource resource : stack.getValue()) {
                try (InputStream in = resource.open()) {
                    byPack.computeIfAbsent(resource.sourcePackId(), k -> new ArrayList<>())
                            .add(new VirtualOverlaySource.OverlayEntry(relative, in.readAllBytes()));
                } catch (IOException e) {
                    LOGGER.warn("Foundry Apparatus could not read {} from {}: {}", relative, resource.sourcePackId(), e.getMessage());
                }
            }
        }
        List<VirtualOverlaySource> overlays = new ArrayList<>();
        byPack.forEach((pack, entries) -> overlays.add(new VirtualOverlaySource(pack, order.getOrDefault(pack, 0), entries)));
        RuntimeSnapshotHolder.prepareReload(overlays);
        return overlays;
    }

    @Override
    protected void apply(List<VirtualOverlaySource> overlays, ResourceManager resources, ProfilerFiller profiler) {
        // The commit runs when the game finished applying recipes and tags (see the loader hooks).
    }
}
