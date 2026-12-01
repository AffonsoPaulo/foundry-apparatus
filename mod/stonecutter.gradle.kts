stonecutter active "1.21.1-neoforge"

stonecutter parameters {
    val (version, loader) = current.project.split('-', limit = 2)

    // Applies version- and loader-specific properties from `stonecutter.properties.toml`.
    properties {
        tags(version, loader)
    }

    // Exposes the loader as a constant for versioned comments (allowed only in dev.affonso.foundryapparatus.mod.version).
    constants {
        match(loader, "fabric", "neoforge")
    }
}
