package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.BlockPhysicalProperties;
import java.util.Locale;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;

/** The game's sound type and map colour for the JSON names. */
public final class BlockSounds {

    private BlockSounds() {
    }

    /** The vanilla constant with this lower-case name; the loader only accepts names listed in the model. */
    public static SoundType preset(String name) {
        try {
            return (SoundType) SoundType.class.getField(name.toUpperCase(Locale.ROOT)).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("unknown sound preset " + name, e);
        }
    }

    public static MapColor mapColor(String name) {
        try {
            return (MapColor) MapColor.class.getField(name.toUpperCase(Locale.ROOT)).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("unknown map colour " + name, e);
        }
    }

    public static SoundType of(BlockPhysicalProperties.BlockSound sound) {
        SoundType base = preset(sound.preset());
        return sound.customized() ? new Custom(base, sound) : base;
    }

    /** The preset with single events replaced; events are looked up when played, so any mod's sounds work. */
    private static final class Custom extends SoundType {

        private final SoundType base;
        private final BlockPhysicalProperties.BlockSound sound;

        Custom(SoundType base, BlockPhysicalProperties.BlockSound sound) {
            super((float) sound.volume(), (float) sound.pitch(), base.getBreakSound(), base.getStepSound(), base.getPlaceSound(),
                    base.getHitSound(), base.getFallSound());
            this.base = base;
            this.sound = sound;
        }

        private SoundEvent event(String name, SoundEvent fallback) {
            Identifier id = sound.events().get(name);
            if (id == null) {
                return fallback;
            }
            ResourceLocation location = ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
            return BuiltInRegistries.SOUND_EVENT.getOptional(location).orElseGet(() -> SoundEvent.createVariableRangeEvent(location));
        }

        @Override
        public SoundEvent getBreakSound() {
            return event("break", base.getBreakSound());
        }

        @Override
        public SoundEvent getStepSound() {
            return event("step", base.getStepSound());
        }

        @Override
        public SoundEvent getPlaceSound() {
            return event("place", base.getPlaceSound());
        }

        @Override
        public SoundEvent getHitSound() {
            return event("hit", base.getHitSound());
        }

        @Override
        public SoundEvent getFallSound() {
            return event("fall", base.getFallSound());
        }
    }
}
