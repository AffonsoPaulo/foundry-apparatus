package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * How an experience storage shows up to other mods' pipes and tanks: as a liquid experience fluid. Points are stored; whole
 * points move as fluid at a rate in millibuckets per point.
 *
 * @param exposed whether pipes see the storage at all ({@code "fluid": "none"} hides it)
 * @param output the fluid drained from the storage; empty means the first source fluid of the accepted tags, by id
 * @param accept the fluids pipes may fill it with (ids or tags); the output fluid is always accepted too
 * @param millibucketsPerPoint the rate for any accepted fluid without its own rate (NeoForge's standard is 20)
 * @param rates a rate per fluid, overriding {@code millibucketsPerPoint}
 */
public record XpFluidSpec(boolean exposed, Optional<Identifier> output, List<ResourceRef> accept, int millibucketsPerPoint,
        Map<Identifier, Integer> rates) {

    /** NeoForge's {@code c:experience} tag: "Standard unit for experience is 20mb per 1 experience". */
    public static final Identifier EXPERIENCE_TAG = Identifier.of("c", "experience");
    public static final int STANDARD_RATE = 20;
    public static final int MAX_RATE = 1_000_000;

    /** The default: any fluid tagged {@code c:experience}, at 20 mB per point. */
    public static final XpFluidSpec AUTO = new XpFluidSpec(true, Optional.empty(),
            List.of(new ResourceRef(EXPERIENCE_TAG, true, SourceSpan.file("<built-in>"))), STANDARD_RATE, Map.of());

    /** Hidden from pipes. */
    public static final XpFluidSpec NONE = new XpFluidSpec(false, Optional.empty(), List.of(), STANDARD_RATE, Map.of());

    public XpFluidSpec {
        accept = List.copyOf(accept);
        rates = Map.copyOf(rates);
    }

    /** Millibuckets per point for a fluid. */
    public int rate(Identifier fluid) {
        return rates.getOrDefault(fluid, millibucketsPerPoint);
    }
}
