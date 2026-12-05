package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.WidgetDescriptor;

/** A GUI widget type an addon adds. Its renderer is bound through the Minecraft-facing API. */
public interface CustomGuiWidgetFactory {

    /** @return the widget's id, parameters and binding, checked when packs are validated */
    WidgetDescriptor descriptor();
}
