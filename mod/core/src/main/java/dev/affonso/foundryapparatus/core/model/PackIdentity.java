package dev.affonso.foundryapparatus.core.model;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Who made the content of the pack folder, from its optional root {@code pack.json}: a display name, an author, the
 * namespaces it speaks for, and how content is credited where other mods show a block's or item's origin (Jade's mod
 * line, the default creative tab, the item tooltip). Cosmetic only: never compared between client and server.
 *
 * @param namespaces the namespaces credited to this pack; empty means every namespace of the pack folder
 * @param format the credit text; {@code {pack}} is replaced by the name
 */
public record PackIdentity(Optional<String> name, Optional<String> author, List<String> namespaces, boolean attribution,
        String format, boolean tooltip) {

    /** What content is credited to without a name. */
    public static final String MOD_NAME = "Foundry Apparatus";
    public static final String DEFAULT_FORMAT = "{pack} · " + MOD_NAME;
    public static final int MAX_TEXT = 64;
    public static final PackIdentity NONE = new PackIdentity(Optional.empty(), Optional.empty(), List.of(), true, DEFAULT_FORMAT, true);

    public PackIdentity {
        namespaces = List.copyOf(namespaces);
    }

    /** Whether content of {@code namespace} is this pack's (the mod's own namespace never is). */
    public boolean covers(String namespace) {
        return !namespace.equals("foundry_apparatus") && (namespaces.isEmpty() || namespaces.contains(namespace));
    }

    /**
     * The mod id reported as the creator of the pack's items ({@code Item#getCreatorModId}), which JEI and others turn into
     * a mod name. A viewer can only show a real mod's name, not the credit text, so this is {@code foundry_apparatus}
     * (shown as "Foundry Apparatus"), matching {@link #credit} except where the credit is the pack's name alone (the author
     * named the pack and turned attribution off): there the namespace is kept, as it would be without Foundry.
     */
    public String creatorModId(String namespace) {
        return covers(namespace) && !attribution && name.isPresent() ? namespace : "foundry_apparatus";
    }

    /**
     * The credit shown for content of {@code namespace}: {@code "<name> · Foundry Apparatus"} by default, the name alone
     * with attribution off, and {@code "Foundry Apparatus"} without a name or for a namespace the pack does not cover.
     */
    public String credit(String namespace) {
        if (!covers(namespace) || name.isEmpty()) {
            return MOD_NAME;
        }
        return attribution ? format.replace("{pack}", name.get()) : name.get();
    }

    /** The default creative tab's title: the credit, as for any covered namespace. */
    public String tabTitle() {
        if (name.isEmpty()) {
            return MOD_NAME;
        }
        return attribution ? format.replace("{pack}", name.get()) : name.get();
    }

    /** Whether item tooltips get an origin line for content of {@code namespace}. */
    public boolean tooltipLine(String namespace) {
        return covers(namespace) && attribution && tooltip;
    }

    /** The namespaces credited, given every namespace that has content. */
    public Set<String> credited(Set<String> contentNamespaces) {
        return contentNamespaces.stream().filter(this::covers).collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
    }
}
