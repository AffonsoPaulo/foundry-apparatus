package dev.affonso.foundryapparatus.api.v1;

/**
 * An API version, {@code major.minor}. An extension compiled against {@code required} works on a Foundry that provides
 * {@code provided} when the majors are equal and the required minor is not newer.
 *
 * @param major the major version; it changes only with a mod major version
 * @param minor the minor version; it grows when API elements are added
 */
public record ApiVersion(int major, int minor) {

    /**
     * Whether an extension that requires this version can run on {@code provided}.
     *
     * @param provided the version Foundry provides
     * @return {@code true} when the majors match and this minor is not newer than the provided one
     */
    public boolean runsOn(ApiVersion provided) {
        return provided != null && major == provided.major && minor <= provided.minor;
    }

    /** @return {@code major.minor} */
    @Override
    public String toString() {
        return major + "." + minor;
    }
}
