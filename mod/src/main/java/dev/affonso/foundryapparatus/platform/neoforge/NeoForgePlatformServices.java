package dev.affonso.foundryapparatus.platform.neoforge;

import com.google.gson.JsonObject;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import net.neoforged.fml.ModList;

/** NeoForge implementation of {@link PlatformServices}. */
public final class NeoForgePlatformServices implements PlatformServices {

    @Override
    public String platformName() {
        return "neoforge";
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    /** NeoForge's {@code neoforge:components} ingredient (same semantics as Foundry component predicates). */
    @Override
    public JsonObject componentIngredient(String items, JsonObject components, boolean strict) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "neoforge:components");
        json.addProperty("items", items);
        json.add("components", components);
        json.addProperty("strict", strict);
        return json;
    }
}
