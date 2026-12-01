package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.AuxiliaryBlockDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.block.Block;

/**
 * An auxiliary block (casing, hatch) registered from its JSON definition. Hatch behaviour arrives with spec 002 US4;
 * until then a hatch is placed and broken like a casing.
 */
public final class AuxiliaryBlock extends Block {

    private final String displayName;

    public AuxiliaryBlock(AuxiliaryBlockDefinition definition) {
        super(SingleApparatusBlock.properties(definition.properties()));
        this.displayName = definition.displayName();
    }

    @Override
    public MutableComponent getName() {
        return Component.translatableWithFallback(getDescriptionId(), displayName);
    }
}
