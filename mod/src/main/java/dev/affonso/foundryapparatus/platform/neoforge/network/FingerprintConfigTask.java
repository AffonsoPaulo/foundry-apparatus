package dev.affonso.foundryapparatus.platform.neoforge.network;

import dev.affonso.foundryapparatus.mod.network.FingerprintPayloads;
import java.util.function.Consumer;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ConfigurationTask;
import net.neoforged.neoforge.network.configuration.ICustomConfigurationTask;

/** Configuration task: sends the server's fingerprint; the client's answer finishes it or ends the connection. */
public record FingerprintConfigTask() implements ICustomConfigurationTask {

    public static final ConfigurationTask.Type TYPE = new ConfigurationTask.Type(ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "fingerprint"));

    @Override
    public void run(Consumer<CustomPacketPayload> sender) {
        sender.accept(new FingerprintPayloads.Check(FingerprintPayloads.local()));
    }

    @Override
    public ConfigurationTask.Type type() {
        return TYPE;
    }
}
