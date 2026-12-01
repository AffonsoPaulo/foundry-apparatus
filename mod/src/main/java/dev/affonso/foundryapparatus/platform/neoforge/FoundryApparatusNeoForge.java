package dev.affonso.foundryapparatus.platform.neoforge;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.Platform;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.validation.DiagnosticReportFormatter;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.language.IModInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** NeoForge entrypoint of Foundry Apparatus. */
@Mod(FoundryApparatusNeoForge.MOD_ID)
public final class FoundryApparatusNeoForge {

    public static final String MOD_ID = "foundry_apparatus";
    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    public FoundryApparatusNeoForge(IEventBus modEventBus, ModContainer modContainer) {
        PlatformServices.install(new NeoForgePlatformServices());
        LOGGER.info("Foundry Apparatus {} initializing on NeoForge", modContainer.getModInfo().getVersion());
        bootstrapPack();
    }

    /**
     * Smoke bootstrap of validation pass 1 over {@code <game dir>/foundry_apparatus/}: logs the readable report.
     * Validation pass 2, the reload listener and registration placeholders belong to spec 002.
     */
    private static void bootstrapPack() {
        Path packRoot = FMLPaths.GAMEDIR.get().resolve("foundry_apparatus");
        try {
            String mcVersion = ModList.get().getModContainerById("minecraft")
                    .map(c -> c.getModInfo().getVersion().toString()).orElse("1.21.1");
            Set<String> mods = ModList.get().getMods().stream().map(IModInfo::getModId).collect(Collectors.toSet());
            LoadEnvironment env = new LoadEnvironment(SemanticVersion.tryParse(mcVersion).orElse(SemanticVersion.parse("1.21.1")),
                    Platform.NEOFORGE, mods, Set.of(), ResourceTypeRegistry.baseTypes(), BuiltinVocabulary.registry());
            LoadSnapshot snapshot = new FoundryPackLoader().loadStartup(packRoot, env, DefensiveLimits.defaults());
            String report = DiagnosticReportFormatter.formatReadableReport(snapshot);
            String summary = "Loaded " + snapshot.startup().entries().size() + " startup definitions and "
                    + snapshot.reloadable().recipes().size() + " recipes from " + packRoot + " in " + snapshot.metrics().durationMillis()
                    + " ms (fingerprint " + snapshot.contentFingerprint().substring(0, 12) + ")";
            if (snapshot.hasErrors()) {
                LOGGER.warn("{}\n{}", summary, report);
            } else {
                LOGGER.info("{}\n{}", summary, report);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Foundry Apparatus could not validate {}; definitions were not loaded", packRoot, e);
        }
    }
}
