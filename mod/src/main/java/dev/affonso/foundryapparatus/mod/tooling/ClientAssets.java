package dev.affonso.foundryapparatus.mod.tooling;

import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Access to the client's resources from shared code, without loading client classes on a dedicated server: the client
 * entrypoint installs the lister; on a dedicated server none is installed and catalogs carry no assets.
 */
public final class ClientAssets {

    private static volatile Supplier<Optional<PackCatalog.Assets>> lister = Optional::empty;

    private ClientAssets() {
    }

    public static void install(Supplier<Optional<PackCatalog.Assets>> clientLister) {
        lister = clientLister;
    }

    /** Every model, texture, blockstate and sound the client knows, when this game has a client. */
    public static Optional<PackCatalog.Assets> list() {
        return lister.get();
    }
}
