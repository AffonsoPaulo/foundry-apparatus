package dev.affonso.foundryapparatus.mod.client.visual;

import dev.affonso.foundryapparatus.mod.client.config.FoundryClientConfigKeys.ClientSettings;
import java.util.function.Supplier;

/** The client config values the visual code reads, installed by the platform's client entrypoint. */
public final class ClientVisualSettings {

    private static volatile Supplier<ClientSettings> source = ClientSettings::defaults;

    private ClientVisualSettings() {
    }

    public static void install(Supplier<ClientSettings> settings) {
        source = settings;
    }

    public static ClientSettings get() {
        return source.get();
    }
}
