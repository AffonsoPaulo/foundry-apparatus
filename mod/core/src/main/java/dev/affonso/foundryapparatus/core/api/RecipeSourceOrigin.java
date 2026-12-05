package dev.affonso.foundryapparatus.core.api;

/** Where a machine recipe came from; attached to diagnostics of single-document recipe validation. */
public enum RecipeSourceOrigin {
    PACK_FOLDER,
    DATAPACK,
    KUBEJS,
    CRAFTTWEAKER,
    /** Made from another recipe type by a {@code foundry_apparatus:recipe_import}. */
    IMPORT
}
