package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.TriggerDescriptor;

/** A logic trigger an addon adds. The addon fires it through the Minecraft-facing API. */
public interface CustomTriggerFactory {

    /** @return the trigger's id, parameters and machine shapes, checked when packs are validated */
    TriggerDescriptor descriptor();
}
